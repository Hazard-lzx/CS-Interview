package com.csinterview.interview.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.interview.dto.InterviewCreateDTO;
import com.csinterview.common.pojo.interview.entity.InterviewMessage;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.common.pojo.interview.entity.InterviewSession;
import com.csinterview.common.pojo.interview.vo.InterviewCreateVO;
import com.csinterview.common.pojo.interview.vo.InterviewDetailVO;
import com.csinterview.common.pojo.interview.vo.InterviewSessionVO;
import com.csinterview.common.pojo.interview.vo.InterviewStatsVO;
import com.csinterview.common.pojo.question.vo.RandomQuestionVO;
import com.csinterview.common.pojo.user.vo.ActiveResumeVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.interview.feign.QuestionClient;
import com.csinterview.interview.feign.UserInternalClient;
import com.csinterview.interview.mapper.InterviewMessageMapper;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.csinterview.interview.mapper.InterviewSessionMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 面试会话（M7 m7-1）：创建组卷落库、历史分页、详情回放、统计。
 *
 * 关键决策（M7 上下文包 §3.2）：
 * - 创建会话只落库，不调 ai-service；首次连 /stream 后由桥接层调 /start 产开场白
 * - threadId 固定 interview-{sessionId}（与 M6 checkpointer 对齐）
 * - 组卷结果（preselectedQuestions）序列化进 session.config，供 /start 时取出
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewSessionService {

    /** 组卷弱项优先占比（03 文档 §2.1 默认值，弱项逻辑在 question 侧） */
    private static final double WEAK_RATIO = 0.6;
    /** 简历技能加权占比（M11，技能关联题优先抽取） */
    private static final double RESUME_BOOST_RATIO = 0.4;
    private static final int TYPE_BAGU = 2;
    private static final int TYPE_CODING = 3;
    private static final int HISTORY_LIMIT = 20;
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 会话状态 */
    public static final int STATUS_CREATED = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_FINISHED = 2;
    public static final int STATUS_INTERRUPTED = 3;

    private final InterviewSessionMapper sessionMapper;
    private final InterviewMessageMapper messageMapper;
    private final InterviewReportMapper reportMapper;
    private final QuestionClient questionClient;
    private final UserInternalClient userInternalClient;
    private final ObjectMapper objectMapper;

    @Value("${internal-token}")
    private String internalToken;

    /**
     * 创建面试会话：组卷（Feign 调 question /random）→ 落库。
     * 不调 ai-service（首次连 /stream 才 /start）。
     *
     * <p>M11 简历驱动：project 项目面要求生效简历（虚拟亮点队列由 ai-service 从
     * resumeContext 展开）；technical/bagu + resumeEnabled 时技能映射加权组卷、
     * resumeContext 注入（均落 config，/start 时取出透传）。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public InterviewCreateVO create(long userId, InterviewCreateDTO dto) {
        boolean projectType = "project".equals(dto.getInterviewType());
        boolean codingEnabled = !projectType && Boolean.TRUE.equals(dto.getConfig().getCodingEnabled());
        boolean resumeEnabled = Boolean.TRUE.equals(dto.getResumeEnabled());

        // 生效简历（M11）：项目面必填，普通面 resumeEnabled 时注入
        Map<String, Object> resumeContext = null;
        Long resumeId = null;
        if (projectType || resumeEnabled) {
            Map<String, Object> active = fetchActiveResume(userId);
            if (active == null) {
                if (projectType) {
                    throw new BizException(ErrorCode.BAD_REQUEST.getCode(),
                            "项目深挖面需要先上传并激活简历");
                }
                log.info("userId={} 无生效简历，resumeEnabled 降级为普通组卷", userId);
            } else {
                resumeContext = active;
                resumeId = (Long) active.get("_resumeId");
                active.remove("_resumeId");
            }
        }

        List<Map<String, Object>> preselected = new ArrayList<>();
        int questionCount;
        if (projectType) {
            // 项目面不预组卷：ai-service 从 resumeContext.projects 展开亮点虚拟队列（P11）
            questionCount = countHighlights(resumeContext);
            if (questionCount == 0) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(),
                        "简历项目缺少亮点描述，无法生成项目深挖问题");
            }
        } else {
            int baguTarget = codingEnabled ? dto.getQuestionCount() - 1 : dto.getQuestionCount();
            // 组卷：简历技能加权（M11，技能名交 question 侧映射知识点）+ 弱项优先；算法题 1 道
            String skills = resumeEnabled && resumeContext != null
                    ? skillNames(resumeContext) : null;
            if (baguTarget > 0) {
                preselected.addAll(toPreselected(randomQuestions(TYPE_BAGU, dto.getPositionType(),
                        baguTarget, userId, skills)));
            }
            if (codingEnabled) {
                // 算法题（LeetCode hot100）positionType 恒为 common，不按岗位过滤
                List<Map<String, Object>> coding = toPreselected(randomQuestions(TYPE_CODING,
                        null, 1, null, null));
                if (coding.isEmpty()) {
                    log.warn("无可用算法题，本场面试降级为纯八股");
                } else {
                    preselected.addAll(coding);
                }
            }
            if (preselected.isEmpty()) {
                throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "题库可用题目不足，无法组卷");
            }
            questionCount = preselected.size();
        }

        // config 落库：编码开关 + 追问上限 + 组卷结果 + 简历上下文（/start 时取出传 ai-service）
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("codingEnabled", codingEnabled);
        config.put("followupMax", dto.getConfig().getFollowupMax());
        config.put("resumeEnabled", resumeEnabled && resumeContext != null);
        config.put("preselectedQuestions", preselected);
        if (resumeContext != null) {
            config.put("resumeContext", resumeContext);
        }

        InterviewSession session = new InterviewSession();
        session.setUserId(userId);
        session.setPositionType(dto.getPositionType());
        session.setInterviewType(dto.getInterviewType());
        session.setDifficulty(dto.getDifficulty());
        session.setQuestionCount(questionCount);
        session.setResumeId(resumeId);
        session.setConfig(toJson(config));
        session.setStatus(STATUS_CREATED);
        // thread_id NOT NULL：先占位，拿到自增 id 后更新为 interview-{id}
        session.setThreadId("pending");
        sessionMapper.insert(session);

        // threadId = interview-{sessionId}（需先拿自增 id）
        session.setThreadId("interview-" + session.getId());
        sessionMapper.updateById(session);

        log.info("创建面试会话 userId={} sessionId={} threadId={} type={} 题目数={} 含算法题={} 简历驱动={}",
                userId, session.getId(), session.getThreadId(), dto.getInterviewType(),
                questionCount, codingEnabled, resumeId != null);
        InterviewCreateVO vo = new InterviewCreateVO();
        vo.setSessionId(session.getId());
        vo.setThreadId(session.getThreadId());
        vo.setStatus("CREATED");
        return vo;
    }

    /** 我的面试历史分页（selectCount + LIMIT 手动分页，项目未配分页拦截器） */
    public PageResult<InterviewSessionVO> page(long userId, Integer status, PageParam param) {
        LambdaQueryWrapper<InterviewSession> condition = new LambdaQueryWrapper<InterviewSession>()
                .eq(InterviewSession::getUserId, userId)
                .eq(status != null, InterviewSession::getStatus, status);
        long total = sessionMapper.selectCount(condition);
        if (total == 0) {
            return PageResult.empty();
        }
        List<InterviewSession> sessions = sessionMapper.selectList(condition
                .orderByDesc(InterviewSession::getId)
                .last("LIMIT " + param.getOffset() + "," + param.getEffectivePageSize()));
        Map<Long, Integer> scores = finishedScores(sessions.stream()
                .map(InterviewSession::getId).toList());
        List<InterviewSessionVO> records = sessions.stream().map(s -> {
            InterviewSessionVO vo = new InterviewSessionVO();
            vo.setSessionId(s.getId());
            vo.setPositionType(s.getPositionType());
            vo.setInterviewType(s.getInterviewType());
            vo.setDifficulty(s.getDifficulty());
            vo.setQuestionCount(s.getQuestionCount());
            vo.setStatus(s.getStatus());
            vo.setCurrentStage(s.getCurrentStage());
            vo.setOverallScore(scores.get(s.getId()));
            vo.setStartedAt(s.getStartedAt());
            vo.setEndedAt(s.getEndedAt());
            vo.setCreatedAt(s.getCreatedAt());
            return vo;
        }).toList();
        return PageResult.of(total, records);
    }

    /** 会话详情（含消息回放，断线重连/历史查看用） */
    public InterviewDetailVO detail(long userId, long sessionId) {
        InterviewSession session = requireOwned(userId, sessionId);

        InterviewDetailVO vo = new InterviewDetailVO();
        vo.setSessionId(session.getId());
        vo.setThreadId(session.getThreadId());
        vo.setPositionType(session.getPositionType());
        vo.setInterviewType(session.getInterviewType());
        vo.setDifficulty(session.getDifficulty());
        vo.setQuestionCount(session.getQuestionCount());
        vo.setStatus(session.getStatus());
        vo.setCurrentStage(session.getCurrentStage());
        vo.setStartedAt(session.getStartedAt());
        vo.setEndedAt(session.getEndedAt());
        vo.setCreatedAt(session.getCreatedAt());

        InterviewReport report = reportMapper.selectOne(
                new LambdaQueryWrapper<InterviewReport>().eq(InterviewReport::getSessionId, sessionId));
        vo.setReportStatus(report == null ? null : report.getStatus());

        vo.setMessages(messageMapper.selectList(
                        new LambdaQueryWrapper<InterviewMessage>()
                                .eq(InterviewMessage::getSessionId, sessionId)
                                .orderByAsc(InterviewMessage::getId))
                .stream().map(m -> {
                    InterviewDetailVO.MessageVO mvo = new InterviewDetailVO.MessageVO();
                    mvo.setMessageId(m.getId());
                    mvo.setRole(m.getRole());
                    mvo.setStage(m.getStage());
                    mvo.setContent(m.getContent());
                    mvo.setMeta(m.getMeta());
                    mvo.setCreatedAt(m.getCreatedAt());
                    return mvo;
                }).toList());
        return vo;
    }

    /** 面试统计：场次、平均分、四维雷达历史 */
    public InterviewStatsVO stats(long userId) {
        InterviewStatsVO vo = new InterviewStatsVO();
        vo.setTotalCount(sessionMapper.selectCount(
                new LambdaQueryWrapper<InterviewSession>().eq(InterviewSession::getUserId, userId)));
        vo.setFinishedCount(sessionMapper.selectCount(
                new LambdaQueryWrapper<InterviewSession>()
                        .eq(InterviewSession::getUserId, userId)
                        .eq(InterviewSession::getStatus, STATUS_FINISHED)));
        vo.setActiveCount(sessionMapper.selectCount(
                new LambdaQueryWrapper<InterviewSession>()
                        .eq(InterviewSession::getUserId, userId)
                        .in(InterviewSession::getStatus,
                                Set.of(STATUS_CREATED, STATUS_RUNNING, STATUS_INTERRUPTED))));

        List<InterviewReport> done = reportMapper.selectList(
                new LambdaQueryWrapper<InterviewReport>()
                        .eq(InterviewReport::getUserId, userId)
                        .eq(InterviewReport::getStatus, 1)
                        .orderByDesc(InterviewReport::getCreatedAt)
                        .last("LIMIT " + HISTORY_LIMIT));
        if (done.isEmpty()) {
            vo.setDimensionAvg(Map.of());
            vo.setHistory(List.of());
            return vo;
        }

        vo.setAvgScore((int) Math.round(done.stream()
                .map(InterviewReport::getOverallScore).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).average().orElse(0)));

        // 四维平均分
        Map<String, Double> dimSum = new LinkedHashMap<>();
        Map<String, Integer> dimCount = new LinkedHashMap<>();
        List<InterviewStatsVO.RadarHistoryItem> history = new ArrayList<>();
        for (InterviewReport r : done) {
            Map<String, Double> dims = parseDimensionScores(r.getDimensionScores());
            dims.forEach((k, v) -> {
                dimSum.merge(k, v, Double::sum);
                dimCount.merge(k, 1, Integer::sum);
            });
            InterviewStatsVO.RadarHistoryItem item = new InterviewStatsVO.RadarHistoryItem();
            item.setSessionId(r.getSessionId());
            item.setReportedAt(r.getCreatedAt() == null ? null : r.getCreatedAt().format(TIME_FORMATTER));
            item.setOverallScore(r.getOverallScore());
            item.setDimensionScores(dims);
            history.add(item);
        }
        vo.setDimensionAvg(dimSum.entrySet().stream().collect(Collectors.toMap(
                Map.Entry::getKey, e -> e.getValue() / dimCount.get(e.getKey()),
                (a, b) -> a, LinkedHashMap::new)));
        vo.setHistory(history);
        return vo;
    }

    /** 取会话组卷配置（preselectedQuestions），供 m7-2 首连 /start 组装 ai-service 请求 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> loadConfig(InterviewSession session) {
        if (session.getConfig() == null || session.getConfig().isBlank()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "会话组卷配置缺失");
        }
        try {
            return objectMapper.readValue(session.getConfig(), new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "会话组卷配置解析失败");
        }
    }

    /** 按用户加载并校验归属（未找到/越权统一 404，避免信息泄露） */
    public InterviewSession requireOwned(long userId, long sessionId) {
        InterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return session;
    }

    /* ---------------- 内部方法 ---------------- */

    private List<RandomQuestionVO> randomQuestions(int type, String positionType, int count,
                                                   Long userId, String skills) {
        R<List<RandomQuestionVO>> response;
        try {
            response = questionClient.random(type, positionType, count, userId, WEAK_RATIO,
                    skills, skills == null ? null : RESUME_BOOST_RATIO);
        } catch (FeignException e) {
            log.error("组卷调用 question 服务失败 type={} positionType={} count={}: {}",
                    type, positionType, count, e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "题库服务暂时不可用，请稍后再试");
        }
        if (response == null || !response.isOk() || response.getData() == null) {
            log.error("组卷返回异常 type={} positionType={}", type, positionType);
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "组卷失败，请稍后再试");
        }
        return response.getData();
    }

    /**
     * 查询生效简历解析结果（M11）：{skills:[{name,level}], projects:[{name,highlights}...],
     * education:{}}，附 _resumeId 临时键；无生效简历/调用失败返回 null（调用方降级）。
     */
    private Map<String, Object> fetchActiveResume(long userId) {
        R<ActiveResumeVO> r;
        try {
            r = userInternalClient.activeResume(userId, internalToken);
        } catch (FeignException e) {
            log.error("查询生效简历失败 userId={}: {}", userId, e.getMessage());
            return null;
        }
        if (r == null || !r.isOk() || r.getData() == null
                || r.getData().getContent() == null || r.getData().getContent().isBlank()) {
            return null;
        }
        try {
            Map<String, Object> content = objectMapper.readValue(r.getData().getContent(),
                    new TypeReference<Map<String, Object>>() {
                    });
            content.put("_resumeId", r.getData().getResumeId());
            return content;
        } catch (JsonProcessingException e) {
            log.error("简历解析内容 JSON 解析失败 userId={}", userId);
            return null;
        }
    }

    /** 技能名逗号拼接（P10 skills [{name,level}] → name 列表，交 question 侧映射知识点） */
    private String skillNames(Map<String, Object> resumeContext) {
        Object skills = resumeContext.get("skills");
        if (!(skills instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        return list.stream()
                .filter(s -> s instanceof Map && ((Map<?, ?>) s).get("name") != null)
                .map(s -> String.valueOf(((Map<?, ?>) s).get("name")))
                .filter(n -> !n.isBlank())
                .collect(Collectors.joining(","));
    }

    /** 项目亮点总数（进度条用）：Σ projects[].highlights 数量 */
    private int countHighlights(Map<String, Object> resumeContext) {
        Object projects = resumeContext == null ? null : resumeContext.get("projects");
        if (!(projects instanceof List<?> list)) {
            return 0;
        }
        return list.stream()
                .filter(p -> p instanceof Map && ((Map<?, ?>) p).get("highlights") instanceof List)
                .mapToInt(p -> ((List<?>) ((Map<?, ?>) p).get("highlights")).size())
                .sum();
    }

    /** RandomQuestionVO → ai-service preselectedQuestions 条目（富字段形态，M6 api.py 事实标准） */
    private List<Map<String, Object>> toPreselected(List<RandomQuestionVO> questions) {
        return questions.stream().map(q -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("questionId", q.getQuestionId());
            item.put("type", q.getType());
            item.put("title", q.getTitle());
            if (q.getKpId() != null) {
                item.put("kpId", q.getKpId());
            }
            // 八股题评分锚点：知识点名分号拼接（ai-service prompts 以字符串渲染）
            if (q.getKpNames() != null && !q.getKpNames().isEmpty()) {
                item.put("keyPoints", String.join(";", q.getKpNames()));
            }
            if (q.getType() != null && q.getType() == TYPE_CODING) {
                item.put("content", q.getContent());
                item.put("sampleCases", q.getSampleCases());
                item.put("timeLimitMs", q.getTimeLimitMs() == null ? 2000 : q.getTimeLimitMs());
                item.put("memoryLimitKb", q.getMemoryLimitKb() == null ? 262144 : q.getMemoryLimitKb());
                if (q.getLanguage() != null) {
                    item.put("languages", List.of(q.getLanguage()));
                }
            }
            return item;
        }).collect(Collectors.toList());
    }

    /** 批量取已完成报告的总分（session_id → overallScore，仅 status=1） */
    private Map<Long, Integer> finishedScores(List<Long> sessionIds) {
        return reportMapper.selectList(
                        new LambdaQueryWrapper<InterviewReport>()
                                .in(InterviewReport::getSessionId, sessionIds)
                                .eq(InterviewReport::getStatus, 1))
                .stream().collect(Collectors.toMap(InterviewReport::getSessionId,
                        r -> r.getOverallScore() == null ? 0 : r.getOverallScore(), (a, b) -> a));
    }

    private Map<String, Double> parseDimensionScores(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Double> dims = objectMapper.readValue(json,
                    new TypeReference<Map<String, Double>>() {
                    });
            return dims == null ? Map.of() : dims;
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "会话配置序列化失败");
        }
    }
}
