package com.csinterview.interview.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.interview.dto.InternalReportDTO;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.common.pojo.interview.vo.InterviewReportVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.util.JsonUtils;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 面试报告：ai-service 回调落库（UPSERT by session_id）+ 用户侧查询。
 *
 * <p>final 事件时已建 status=0 占位行，ai-service 生成完成后回调本服务置 1/2。
 * 生成请求投递状态同表持久化，Kafka 不可达时由 ReportMessageProducer 定时补发；
 * 不阻塞面试主流程，也不会永久停留在无人重试的“生成中”。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewReportService {

    private final InterviewReportMapper reportMapper;
    private final ObjectMapper objectMapper;
    private final com.csinterview.interview.messaging.BehaviorEventProducer behaviorEventProducer;

    /** ai-service 回调落库：按 session_id UPSERT（占位行 status 0→1/2；无占位行则插入） */
    public void saveFromAi(InternalReportDTO dto) {
        if (dto.getSessionId() == null) {
            log.error("report callback missing sessionId, skip: {}", dto);
            throw new BizException(ErrorCode.BAD_REQUEST, "sessionId 不能为空");
        }
        InterviewReport report = reportMapper.selectOne(new LambdaQueryWrapper<InterviewReport>()
                .eq(InterviewReport::getSessionId, dto.getSessionId()));
        boolean exists = report != null;
        if (!exists) {
            report = new InterviewReport();
            report.setSessionId(dto.getSessionId());
            report.setUserId(dto.getUserId() == null ? 0L : dto.getUserId());
        }

        report.setStatus(dto.getStatus());
        if (Integer.valueOf(1).equals(dto.getStatus())) {
            report.setOverallScore(clampScore(dto.getOverallScore()));
            report.setDimensionScores(dto.getDimensionScores() == null
                    ? "{}" : JsonUtils.toJson(dto.getDimensionScores()));
            report.setSummary(nullToEmpty(dto.getSummary()));
            report.setStrengths(JsonUtils.toJsonOrDefault(dto.getStrengths(), "[]"));
            report.setWeaknesses(JsonUtils.toJsonOrDefault(dto.getWeaknesses(), "[]"));
            report.setSuggestions(JsonUtils.toJsonOrDefault(dto.getSuggestions(), "[]"));
            report.setQuestionReviews(JsonUtils.toJsonOrDefault(dto.getQuestionReviews(), "[]"));
            report.setScoreBreakdown(dto.getScoreBreakdown() == null
                    ? "{}" : JsonUtils.toJson(dto.getScoreBreakdown()));
        } else {
            // 失败：保留占位默认值，summary 记失败原因（前端轮询提示）
            report.setOverallScore(0);
            report.setDimensionScores("{}");
            report.setStrengths("[]");
            report.setWeaknesses("[]");
            report.setSuggestions("[]");
            report.setQuestionReviews("[]");
            report.setScoreBreakdown("{}");
            report.setSummary("报告生成失败：" + nullToEmpty(dto.getError()) + "，可稍后重新结束面试触发重试");
        }

        if (exists) {
            reportMapper.updateById(report);
        } else {
            reportMapper.insert(report);
        }
        log.info("report callback saved, sessionId={} status={} upsert={}",
                dto.getSessionId(), dto.getStatus(), exists);

        // 报告生成成功 → INTERVIEW 行为事件（旁路，失败仅告警）
        if (Integer.valueOf(1).equals(dto.getStatus()) && report.getUserId() != null
                && report.getUserId() > 0) {
            behaviorEventProducer.sendInterviewEvent(report.getUserId(),
                    dto.getSessionId(), report.getOverallScore() == null ? null
                            : report.getOverallScore().doubleValue());
        }
    }

    /** 用户查询报告（GET /{id}/report，status=0 时前端轮询）。归属校验由调用方（Controller）完成 */
    public InterviewReportVO get(long sessionId) {
        InterviewReport report = reportMapper.selectOne(new LambdaQueryWrapper<InterviewReport>()
                .eq(InterviewReport::getSessionId, sessionId));
        if (report == null) {
            return null;
        }
        InterviewReportVO vo = new InterviewReportVO();
        vo.setSessionId(sessionId);
        vo.setStatus(report.getStatus());
        vo.setCreatedAt(report.getCreatedAt());
        if (Integer.valueOf(1).equals(report.getStatus())) {
            vo.setOverallScore(report.getOverallScore());
            vo.setDimensionScores(parse(report.getDimensionScores(),
                    new TypeReference<Map<String, Integer>>() {
                    }));
            vo.setSummary(report.getSummary());
            vo.setStrengths(parse(report.getStrengths(), new TypeReference<List<String>>() {
            }));
            vo.setWeaknesses(parse(report.getWeaknesses(),
                    new TypeReference<List<Map<String, String>>>() {
                    }));
            vo.setSuggestions(parse(report.getSuggestions(), new TypeReference<List<String>>() {
            }));
            vo.setQuestionReviews(parse(report.getQuestionReviews(),
                    new TypeReference<List<Map<String, Object>>>() {
                    }));
            vo.setScoreBreakdown(parse(report.getScoreBreakdown(),
                    new TypeReference<Map<String, Object>>() {
                    }));
        }
        return vo;
    }

    private int clampScore(Integer score) {
        if (score == null) {
            return 0;
        }
        return Math.max(0, Math.min(100, score));
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private <T> T parse(String json, TypeReference<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("report field parse failed: {}", e.getMessage());
            return null;
        }
    }
}
