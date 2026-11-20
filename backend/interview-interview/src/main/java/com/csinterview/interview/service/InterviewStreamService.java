package com.csinterview.interview.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.interview.dto.CodeSubmitDTO;
import com.csinterview.common.pojo.interview.entity.InterviewMessage;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.common.pojo.interview.entity.InterviewSession;
import com.csinterview.common.pojo.user.vo.KeyResolveVO;
import com.csinterview.common.pojo.judge.dto.JudgeSubmitDTO;
import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.interview.feign.JudgeSubmitClient;
import com.csinterview.interview.feign.UserInternalClient;
import com.csinterview.interview.mapper.InterviewMessageMapper;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.csinterview.interview.mapper.InterviewSessionMapper;
import com.csinterview.interview.messaging.ReportMessageProducer;
import com.csinterview.interview.support.SseEmitterManager;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import java.net.http.HttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SSE 双通道桥接（M7 上下文包 §3.1/§3.2，m7-2 核心）。
 *
 * 职责：
 * - GET /stream：注册 emitter，处理首次连接（/start）与断线重连（/state 回放）
 * - POST /messages：落库用户消息 → 消费 ai-service SSE → 事件转发 + AI 全文落库
 * - POST /end：主动结束
 *
 * 关键：ai-service 的 message_done{tokenIn,tokenOut} 必须替换为 {messageId}
 * 再推前端（4.2 协议）；tokenIn/tokenOut 存 interview_message.meta。
 * BYOK Key 明文只在 Header/内存，绝不落日志/落库。
 */
@Slf4j
@Service
public class InterviewStreamService {

    private static final int ROLE_AI = 0;
    private static final int ROLE_USER = 1;

    private final InterviewSessionService sessionService;
    private final InterviewSessionMapper sessionMapper;
    private final InterviewMessageMapper messageMapper;
    private final InterviewReportMapper reportMapper;
    private final AiInterviewClient aiClient;
    private final UserInternalClient userClient;
    private final SseEmitterManager emitterManager;
    private final ObjectMapper objectMapper;
    private final JudgeSubmitClient judgeSubmitClient;
    private final ReportMessageProducer reportProducer;
    private final String internalToken;
    /** 桥接消费线程池（每请求一个线程读 SSE 流并转发） */
    private final ExecutorService bridgePool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "sse-bridge");
        t.setDaemon(true);
        return t;
    });

    public InterviewStreamService(InterviewSessionService sessionService,
                                   InterviewSessionMapper sessionMapper,
                                   InterviewMessageMapper messageMapper,
                                   InterviewReportMapper reportMapper,
                                   AiInterviewClient aiClient,
                                   UserInternalClient userClient,
                                   SseEmitterManager emitterManager,
                                   ObjectMapper objectMapper,
                                   JudgeSubmitClient judgeSubmitClient,
                                   ReportMessageProducer reportProducer,
                                   @Value("${internal-token}") String internalToken) {
        this.sessionService = sessionService;
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.reportMapper = reportMapper;
        this.aiClient = aiClient;
        this.userClient = userClient;
        this.emitterManager = emitterManager;
        this.objectMapper = objectMapper;
        this.judgeSubmitClient = judgeSubmitClient;
        this.reportProducer = reportProducer;
        this.internalToken = internalToken;
    }

    /**
     * GET /{id}/stream：注册 SSE 通道，立即返回 emitter（HTTP 200）。
     * 首次连接（status=0）触发 /start；断线重连按 /state 回放。
     */
    public SseEmitter openStream(long userId, long sessionId) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        SseEmitter emitter = emitterManager.register(sessionId, null);

        if (session.getStatus() == InterviewSessionService.STATUS_FINISHED) {
            // 已结束：直接回放 final，前端展示历史
            emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
            emitter.complete();
            return emitter;
        }
        // 异步处理首次连接 / 断线重连（不阻塞 HTTP 返回）
        bridgePool.submit(() -> {
            try {
                if (session.getStatus() == InterviewSessionService.STATUS_CREATED) {
                    startInterview(userId, session);
                } else {
                    resumeStream(userId, session);
                }
            } catch (Exception e) {
                log.error("session={} stream 初始化失败", sessionId, e);
                emitterManager.send(sessionId, "error",
                        Map.of("code", 50000, "message", "面试通道初始化失败"));
            }
        });
        return emitter;
    }

    /** POST /{id}/messages：落库用户消息 → 异步桥接 ai-service /message */
    public void sendMessage(long userId, long sessionId, String content) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "面试不在进行中");
        }
        // 落库用户消息
        InterviewMessage userMsg = new InterviewMessage();
        userMsg.setSessionId(sessionId);
        userMsg.setRole(ROLE_USER);
        userMsg.setStage(session.getCurrentStage() == null ? "open" : session.getCurrentStage());
        userMsg.setContent(content);
        messageMapper.insert(userMsg);

        bridgePool.submit(() -> {
            try {
                KeyResolveVO key = resolveByok(userId);
                HttpResponse<java.io.InputStream> response = aiClient.message(session.getThreadId(), content, key, userId);
                bridgeStream(sessionId, session.getCurrentStage(), response);
            } catch (Exception e) {
                log.error("session={} 消息桥接失败", sessionId, e);
                emitterManager.send(sessionId, "error",
                        Map.of("code", 50000, "message", "AI 回复失败，请重试"));
            }
        });
    }

    /** POST /{id}/end：主动结束（进入收尾+final） */
    public void end(long userId, long sessionId) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() == InterviewSessionService.STATUS_FINISHED) {
            return;
        }
        bridgePool.submit(() -> {
            try {
                KeyResolveVO key = resolveByok(userId);
                HttpResponse<java.io.InputStream> response = aiClient.end(session.getThreadId(), key, userId);
                bridgeStream(sessionId, session.getCurrentStage(), response);
            } catch (Exception e) {
                log.error("session={} 结束桥接失败", sessionId, e);
                emitterManager.send(sessionId, "error",
                        Map.of("code", 50000, "message", "结束面试失败"));
            }
        });
    }

    /**
     * POST /{id}/code-submit（m7-3 骨架，M8 改异步真实判题）。
     *
     * submit：代码消息落库（meta 存 submissionNo，代码先保存防丢失）
     * → 调 judge 服务提交（异步判题）→ SSE judge_update{PENDING} 提示判题中。
     * 图保持 interrupt 等待；judge.result 由 JudgeResultConsumer 消费回填。
     * skip：直接回填 action=skip（记 0 分，不调判题不落库）。
     */
    public void codeSubmit(long userId, long sessionId, CodeSubmitDTO dto) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "面试不在进行中");
        }
        boolean skip = "skip".equals(dto.getAction());
        if (!skip && (dto.getCode() == null || dto.getCode().isBlank())) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "提交代码不能为空");
        }
        if (!skip && dto.getQuestionId() == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "缺少题目 ID");
        }

        Map<String, Object> body = new HashMap<>();
        if (skip) {
            body.put("action", "skip");
            bridgePool.submit(() -> {
                try {
                    KeyResolveVO key = resolveByok(userId);
                    HttpResponse<java.io.InputStream> response =
                            aiClient.codeResult(session.getThreadId(), body, key, userId);
                    bridgeStream(sessionId, "coding", response);
                } catch (Exception e) {
                    log.error("session={} 跳过算法题回填失败", sessionId, e);
                    emitterManager.send(sessionId, "error",
                            Map.of("code", 50000, "message", "跳过失败，请重试"));
                }
            });
            return;
        }

        // 1. 提交 judge 服务（同步 HTTP 排队即返回，异步判题）
        String submissionNo;
        try {
            JudgeSubmitDTO judgeDto = new JudgeSubmitDTO();
            judgeDto.setQuestionId(dto.getQuestionId());
            judgeDto.setLanguage(dto.getLanguage());
            judgeDto.setCode(dto.getCode());
            judgeDto.setSessionId(sessionId);
            R<JudgeResultVO> r = judgeSubmitClient.submit(judgeDto, userId);
            if (r == null || !r.isOk() || r.getData() == null) {
                throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "判题提交失败");
            }
            submissionNo = r.getData().getSubmissionNo();
        } catch (FeignException e) {
            log.error("session={} 判题提交失败: {}", sessionId, e.getMessage());
            throw new BizException(ErrorCode.JUDGE_SANDBOX_ERROR.getCode(), "判题服务暂不可用，请稍后重试");
        }

        // 2. 代码提交落库：正文为摘要（防超长代码刷屏），完整代码/提交号存 meta
        //    （judgeResult 由 JudgeResultConsumer 判完后回填进 meta）
        InterviewMessage codeMsg = new InterviewMessage();
        codeMsg.setSessionId(sessionId);
        codeMsg.setRole(ROLE_USER);
        codeMsg.setStage("coding");
        int lines = dto.getCode().split("\n", -1).length;
        codeMsg.setContent(String.format("（已提交代码 %s，%d 行，判题中…）", dto.getLanguage(), lines));
        Map<String, Object> meta = new HashMap<>();
        meta.put("type", "code_submit");
        meta.put("language", dto.getLanguage());
        meta.put("code", dto.getCode());
        meta.put("questionId", dto.getQuestionId());
        meta.put("submissionNo", submissionNo);
        codeMsg.setMeta(toJson(meta));
        messageMapper.insert(codeMsg);

        // 3. 通知前端判题中（04 文档 §4.2 judge_update：进度事件）
        emitterManager.send(sessionId, "judge_update",
                Map.of("submissionNo", submissionNo, "status", "PENDING",
                        "message", "判题中…"));
    }

    /**
     * judge.result 回填（M8，JudgeResultConsumer 调用）：
     * 判题结果写回 code_submit 消息 meta → SSE judge_update 推结果
     * → ai-service /code-result 恢复图（AI 点评流式推送）。
     *
     * <p>judgeResult 结构与 M7 契约对齐（code/language 补充进回填载荷）：
     * {result, passedCases, totalCases, timeMs, memoryKb, error?, code, language}。</p>
     */
    public void resumeWithJudgeResult(JudgeResultEvent event) {
        long sessionId = event.getSessionId();
        InterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            log.warn("judge result 回填跳过：session={} 不存在或非进行中", sessionId);
            return;
        }

        // 1. 结果写回 code_submit 消息 meta（按 submissionNo 定位）
        InterviewMessage codeMsg = messageMapper.selectOne(new LambdaQueryWrapper<InterviewMessage>()
                .eq(InterviewMessage::getSessionId, sessionId)
                .eq(InterviewMessage::getRole, ROLE_USER)
                .like(InterviewMessage::getMeta, "\"" + event.getSubmissionNo() + "\"")
                .orderByDesc(InterviewMessage::getId)
                .last("LIMIT 1"));
        Map<String, Object> meta = readMeta(codeMsg);
        String code = String.valueOf(meta.getOrDefault("code", ""));
        String language = String.valueOf(meta.getOrDefault("language", "java"));
        if (codeMsg != null) {
            meta.put("judgeResult", buildJudgeResult(event, null));
            InterviewMessage update = new InterviewMessage();
            update.setId(codeMsg.getId());
            update.setMeta(toJson(meta));
            update.setContent(String.format("（已提交代码 %s，%s %d/%d）", language,
                    event.getResult() == null ? "SE" : event.getResult(),
                    event.getPassedCases() == null ? 0 : event.getPassedCases(),
                    event.getTotalCases() == null ? 0 : event.getTotalCases()));
            messageMapper.updateById(update);
        }

        // 2. SSE judge_update 推结果（前端展示用例通过情况）
        Map<String, Object> updateEvent = new HashMap<>();
        updateEvent.put("submissionNo", event.getSubmissionNo());
        updateEvent.put("status", event.getStatus());
        updateEvent.put("result", event.getResult());
        updateEvent.put("passedCases", event.getPassedCases());
        updateEvent.put("totalCases", event.getTotalCases());
        updateEvent.put("maxTimeMs", event.getMaxTimeMs());
        updateEvent.put("maxMemoryKb", event.getMaxMemoryKb());
        emitterManager.send(sessionId, "judge_update", updateEvent);

        // 3. 回填 ai-service 恢复图（AI 基于判题结果点评）
        Map<String, Object> body = new HashMap<>();
        body.put("action", "submit");
        body.put("judgeResult", buildJudgeResult(event, Map.of("code", code, "language", language)));
        bridgePool.submit(() -> {
            try {
                KeyResolveVO key = resolveByok(session.getUserId());
                HttpResponse<java.io.InputStream> response =
                        aiClient.codeResult(session.getThreadId(), body, key, session.getUserId());
                bridgeStream(sessionId, "coding", response);
            } catch (Exception e) {
                log.error("session={} 判题结果回填桥接失败", sessionId, e);
                emitterManager.send(sessionId, "error",
                        Map.of("code", 50000, "message", "判题结果回填失败"));
            }
        });
    }

    /** 组装 ai-service /code-result 的 judgeResult（extra 额外键，如 code/language） */
    private Map<String, Object> buildJudgeResult(JudgeResultEvent e, Map<String, Object> extra) {
        Map<String, Object> r = new HashMap<>();
        r.put("result", e.getResult());
        r.put("passedCases", e.getPassedCases() == null ? 0 : e.getPassedCases());
        r.put("totalCases", e.getTotalCases() == null ? 0 : e.getTotalCases());
        r.put("timeMs", e.getMaxTimeMs());
        r.put("memoryKb", e.getMaxMemoryKb());
        String error = e.getCompileError() != null ? e.getCompileError() : e.getRuntimeError();
        if (error != null) {
            r.put("error", error);
        }
        if (e.getFailedCase() != null) {
            r.put("failedCase", e.getFailedCase());
        }
        if (extra != null) {
            r.putAll(extra);
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMeta(InterviewMessage msg) {
        if (msg == null || msg.getMeta() == null || msg.getMeta().isBlank()) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(msg.getMeta(), new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    /* ---------------- 首次连接 / 断线重连 ---------------- */

    /** 首次连接（status=0）：标记进行中 + 调 /start 产开场白 */
    private void startInterview(long userId, InterviewSession session) throws Exception {
        long sessionId = session.getId();
        // 标记进行中
        session.setStatus(InterviewSessionService.STATUS_RUNNING);
        session.setStartedAt(LocalDateTime.now());
        sessionMapper.updateById(session);

        // 组装 /start 请求（含 preselectedQuestions 组卷结果与简历上下文）
        Map<String, Object> config = sessionService.loadConfig(session);
        Map<String, Object> body = new HashMap<>();
        body.put("sessionId", sessionId);
        body.put("userId", userId);
        body.put("positionType", session.getPositionType());
        body.put("interviewType", session.getInterviewType());
        body.put("difficulty", session.getDifficulty());
        body.put("questionCount", session.getQuestionCount());
        body.put("resumeContext", config.get("resumeContext"));
        body.put("config", Map.of(
                "codingEnabled", config.get("codingEnabled"),
                "followupMax", config.get("followupMax")));
        body.put("preselectedQuestions", config.get("preselectedQuestions"));

        KeyResolveVO key = resolveByok(userId);
        HttpResponse<java.io.InputStream> response = aiClient.start(body, key, userId);
        bridgeStream(sessionId, "open", response);
    }

    /** 断线重连（status=1/3）：按 /state 回放摘要或 re-drive */
    private void resumeStream(long userId, InterviewSession session) throws Exception {
        long sessionId = session.getId();
        Map<String, Object> state = aiClient.state(session.getThreadId());
        Map<String, Object> data = extractData(state);

        boolean finished = Boolean.TRUE.equals(data.get("finished"));
        String waitingFor = String.valueOf(data.get("waitingFor"));

        if (finished) {
            emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
            return;
        }
        if ("none".equals(waitingFor)) {
            // 节点中间卡住：调 /start re-drive（M6 续跑语义）
            log.info("session={} 断线重连 re-drive", sessionId);
            KeyResolveVO key = resolveByok(userId);
            Map<String, Object> config = sessionService.loadConfig(session);
            Map<String, Object> body = new HashMap<>();
            body.put("sessionId", sessionId);
            body.put("userId", userId);
            body.put("positionType", session.getPositionType());
            body.put("interviewType", session.getInterviewType());
            body.put("difficulty", session.getDifficulty());
            body.put("questionCount", session.getQuestionCount());
            body.put("resumeContext", config.get("resumeContext"));
            body.put("config", Map.of("codingEnabled", config.get("codingEnabled"),
                    "followupMax", config.get("followupMax")));
            body.put("preselectedQuestions", config.get("preselectedQuestions"));
            HttpResponse<java.io.InputStream> response = aiClient.start(body, key, userId);
            bridgeStream(sessionId, session.getCurrentStage(), response);
        } else {
            // 等待输入：回放 stage 摘要 + interrupt（若等待代码）+ message_done
            // 消息历史前端从 GET /{id} 获取
            Map<String, Object> stageEvent = new HashMap<>();
            stageEvent.put("stage", data.get("stage"));
            stageEvent.put("index", data.get("questionIndex"));
            stageEvent.put("total", data.get("totalQuestions"));
            emitterManager.send(sessionId, "stage", stageEvent);
            if ("code".equals(waitingFor) && data.get("interrupt") != null) {
                emitterManager.send(sessionId, "interrupt", data.get("interrupt"));
            }
            // 回合边界占位：4.2 协议 message_done 只能是 {messageId} 形态，
            // 取最近一条 AI 消息 id（无则 0），前端以此固化气泡/启用输入
            emitterManager.send(sessionId, "message_done",
                    Map.of("messageId", lastAiMessageId(sessionId)));
        }
    }

    /** 最近一条 AI 消息 id（无则 0），重连占位与空流 message_done 替换用 */
    private long lastAiMessageId(long sessionId) {
        InterviewMessage last = messageMapper.selectOne(new LambdaQueryWrapper<InterviewMessage>()
                .eq(InterviewMessage::getSessionId, sessionId)
                .eq(InterviewMessage::getRole, ROLE_AI)
                .orderByDesc(InterviewMessage::getId)
                .last("LIMIT 1"));
        return last == null ? 0L : last.getId();
    }

    /* ---------------- SSE 流消费桥接（核心） ---------------- */

    /**
     * 消费 ai-service SSE 流：事件实时转发到 emitter + 双端落库。
     *
     * - token：累积 AI 全文 + 转发
     * - stage：更新 session.current_stage + 转发
     * - interrupt：原样转发（前端切 Monaco）
     * - message_done{tokenIn,tokenOut}：落库 AI 消息 → 替换为 {messageId} 转发
     * - final：status=2 + ended_at + 建 report 占位 + 转发
     * - error：原样转发
     */
    private void bridgeStream(long sessionId, String initialStage, HttpResponse<java.io.InputStream> response) {
        StringBuilder aiText = new StringBuilder();
        String stage = initialStage == null ? "open" : initialStage;
        String event = null;
        StringBuilder data = new StringBuilder();

        try (var reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim());
                } else if (line.isEmpty() && event != null) {
                    dispatchEvent(sessionId, event, data.toString(), aiText, stage);
                    if ("stage".equals(event)) {
                        stage = parseStage(data.toString(), stage);
                    }
                    event = null;
                    data.setLength(0);
                }
            }
        } catch (Exception e) {
            log.error("session={} SSE 流消费中断", sessionId, e);
            emitterManager.send(sessionId, "error",
                    Map.of("code", 50100, "message", "AI 流式响应中断"));
        }
    }

    private void dispatchEvent(long sessionId, String event, String dataJson,
                                StringBuilder aiText, String stage) {
        try {
            Map<String, Object> data = dataJson.isEmpty() ? Map.of()
                    : objectMapper.readValue(dataJson, new TypeReference<Map<String, Object>>() {
                    });
            switch (event) {
                case "token" -> {
                    String content = String.valueOf(data.getOrDefault("content", ""));
                    aiText.append(content);
                    emitterManager.send(sessionId, "token", Map.of("content", content));
                }
                case "stage" -> {
                    // 更新 current_stage
                    Object st = data.get("stage");
                    if (st != null) {
                        InterviewSession s = new InterviewSession();
                        s.setId(sessionId);
                        s.setCurrentStage(String.valueOf(st));
                        sessionMapper.updateById(s);
                    }
                    emitterManager.send(sessionId, "stage", data);
                }
                case "interrupt" -> emitterManager.send(sessionId, "interrupt", data);
                case "message_done" -> {
                    // 落库 AI 全文，替换为 {messageId} 转发（4.2 协议）
                    if (!aiText.isEmpty()) {
                        InterviewMessage aiMsg = new InterviewMessage();
                        aiMsg.setSessionId(sessionId);
                        aiMsg.setRole(ROLE_AI);
                        aiMsg.setStage(stage);
                        aiMsg.setContent(aiText.toString());
                        aiMsg.setMeta(toJson(Map.of(
                                "tokenIn", data.getOrDefault("tokenIn", 0),
                                "tokenOut", data.getOrDefault("tokenOut", 0))));
                        messageMapper.insert(aiMsg);
                        emitterManager.send(sessionId, "message_done", Map.of("messageId", aiMsg.getId()));
                        aiText.setLength(0);
                    } else {
                        // 空流 message_done（ai-service 断点回放占位）：同样替换为
                        // {messageId} 形态再转发，不得泄漏 tokenIn/tokenOut
                        emitterManager.send(sessionId, "message_done",
                                Map.of("messageId", lastAiMessageId(sessionId)));
                    }
                }
                case "final" -> {
                    // 面试结束：status=2 + ended_at + 建报告占位（status=0，m7-4 消费生成）
                    InterviewSession s = new InterviewSession();
                    s.setId(sessionId);
                    s.setStatus(InterviewSessionService.STATUS_FINISHED);
                    s.setEndedAt(LocalDateTime.now());
                    sessionMapper.updateById(s);
                    InterviewReport report = new InterviewReport();
                    report.setSessionId(sessionId);
                    InterviewSession owner = sessionMapper.selectById(sessionId);
                    report.setUserId(owner == null ? 0L : owner.getUserId());
                    report.setOverallScore(0);
                    report.setDimensionScores("{}");
                    report.setSummary("");
                    report.setStrengths("[]");
                    report.setWeaknesses("[]");
                    report.setSuggestions("[]");
                    report.setStatus(0);
                    reportMapper.insert(report);
                    emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
                    // m7-4：发 Kafka ai.report.generate（fire-and-forget，失败降级为报告停在生成中）
                    reportProducer.sendReportGenerate(sessionId,
                            owner == null ? 0L : owner.getUserId(), "interview-" + sessionId);
                }
                case "error", "ping" -> emitterManager.send(sessionId, event, data);
                default -> emitterManager.send(sessionId, event, data);
            }
        } catch (Exception e) {
            log.error("session={} 事件 {} 处理失败: {}", sessionId, event, e.getMessage());
        }
    }

    /* ---------------- 辅助 ---------------- */

    /** 解析 BYOK 四要素（user 服务 /internal/keys/resolve） */
    private KeyResolveVO resolveByok(long userId) {
        try {
            R<KeyResolveVO> r = userClient.resolveKey(userId, "AI_INTERVIEW", internalToken);
            if (r == null || !r.isOk() || r.getData() == null) {
                throw new BizException(ErrorCode.LLM_UPSTREAM_ERROR.getCode(), "未配置可用 AI Key");
            }
            return r.getData();
        } catch (FeignException e) {
            log.error("user 服务 BYOK resolve 失败 userId={}: {}", userId, e.getMessage());
            throw new BizException(ErrorCode.LLM_UPSTREAM_ERROR.getCode(), "AI Key 解析失败");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractData(Map<String, Object> body) {
        if (body == null) {
            return Map.of();
        }
        Object data = body.get("data");
        if (data instanceof Map) {
            return (Map<String, Object>) data;
        }
        return body;
    }

    private String parseStage(String dataJson, String fallback) {
        try {
            Map<String, Object> d = objectMapper.readValue(dataJson,
                    new TypeReference<Map<String, Object>>() {
                    });
            Object st = d.get("stage");
            return st == null ? fallback : String.valueOf(st);
        } catch (Exception e) {
            return fallback;
        }
    }

    private String toJson(Object v) {
        try {
            return objectMapper.writeValueAsString(v);
        } catch (Exception e) {
            return "{}";
        }
    }
}
