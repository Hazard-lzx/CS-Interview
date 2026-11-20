package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.plan.vo.DashboardVO;
import com.csinterview.common.pojo.plan.vo.KpNameVO;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import com.csinterview.plan.feign.QuestionInternalClient;
import com.csinterview.plan.mapper.BehaviorEventMapper;
import com.csinterview.plan.mapper.MasterySnapshotMapper;
import com.csinterview.common.result.R;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 学习仪表盘聚合（M9，03 文档 §5）：刷题/面试统计来自 behavior_event，
 * 弱项/强项 TopN 来自 mastery_snapshot（idx_user_mastery），知识点名经
 * question 服务内部接口批量补齐（名称服务不可达时降级为空串）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService {

    private static final int TOP_N = 10;

    private final BehaviorEventMapper behaviorEventMapper;
    private final MasterySnapshotMapper masterySnapshotMapper;
    private final QuestionInternalClient questionClient;
    private final JdbcTemplate jdbcTemplate;

    @Value("${internal-token}")
    private String internalToken;

    public DashboardVO dashboard(long userId) {
        DashboardVO vo = new DashboardVO();

        // ---- 刷题统计（QUIZ 事件）----
        Long quizDays = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT DATE(created_at)) FROM behavior_event "
                        + "WHERE user_id=? AND event_type='QUIZ'", Long.class, userId);
        Long totalQuestions = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT question_id) FROM behavior_event "
                        + "WHERE user_id=? AND event_type='QUIZ' AND question_id IS NOT NULL",
                Long.class, userId);
        Double correctRate = jdbcTemplate.queryForObject(
                "SELECT AVG(correct) FROM behavior_event "
                        + "WHERE user_id=? AND event_type='QUIZ' AND correct IS NOT NULL",
                Double.class, userId);
        vo.setQuizDays(quizDays == null ? 0 : quizDays);
        vo.setTotalQuestions(totalQuestions == null ? 0 : totalQuestions);
        vo.setOverallCorrectRate(correctRate);

        // ---- 面试统计（INTERVIEW 事件，一场一条）----
        Long interviewCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT session_id) FROM behavior_event "
                        + "WHERE user_id=? AND event_type='INTERVIEW' AND session_id IS NOT NULL",
                Long.class, userId);
        Double avgScore = jdbcTemplate.queryForObject(
                "SELECT AVG(score) FROM behavior_event "
                        + "WHERE user_id=? AND event_type='INTERVIEW' AND score IS NOT NULL",
                Double.class, userId);
        vo.setInterviewCount(interviewCount == null ? 0 : interviewCount);
        vo.setAvgInterviewScore(avgScore);

        // ---- 弱项/强项 TopN ----
        List<MasterySnapshot> snapshots = masterySnapshotMapper.selectList(
                new LambdaQueryWrapper<MasterySnapshot>()
                        .eq(MasterySnapshot::getUserId, userId)
                        .orderByAsc(MasterySnapshot::getMasteryScore));
        Map<Long, String> names = kpNames(snapshots.stream()
                .map(MasterySnapshot::getKpId).toList());
        Function<MasterySnapshot, DashboardVO.KpPoint> toPoint = s -> {
            DashboardVO.KpPoint p = new DashboardVO.KpPoint();
            p.setKpId(s.getKpId());
            p.setKpName(names.getOrDefault(s.getKpId(), ""));
            p.setMastery(s.getMasteryScore().doubleValue());
            p.setSampleCount(s.getSampleCount());
            return p;
        };
        vo.setWeakPoints(snapshots.stream().limit(TOP_N).map(toPoint).toList());
        vo.setStrongPoints(snapshots.stream()
                .sorted((a, b) -> b.getMasteryScore().compareTo(a.getMasteryScore()))
                .limit(TOP_N).map(toPoint).toList());
        return vo;
    }

    private Map<Long, String> kpNames(List<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return Map.of();
        }
        try {
            R<List<KpNameVO>> resp = questionClient.kpNames(kpIds, internalToken);
            if (resp.getCode() == 0 && resp.getData() != null) {
                return resp.getData().stream()
                        .collect(Collectors.toMap(KpNameVO::getId, KpNameVO::getName));
            }
        } catch (Exception e) {
            log.warn("kp 名称批量查询失败（降级空名）: {}", e.getMessage());
        }
        return Map.of();
    }
}
