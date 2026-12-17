package com.csinterview.interview.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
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
import com.csinterview.common.util.JsonUtils;
import com.csinterview.common.result.R;
import com.csinterview.interview.client.AiInterviewClient;
import com.csinterview.interview.client.JudgeSubmitClient;
import com.csinterview.interview.mapper.InterviewMessageMapper;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.csinterview.interview.mapper.InterviewSessionMapper;
import com.csinterview.interview.messaging.ReportMessageProducer;
import com.csinterview.interview.support.SseEmitterManager;
import com.csinterview.user.service.ApiKeyService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import java.net.http.HttpResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * SSE 双通道桥接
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
    private static final String DISPATCH_PENDING = "PENDING";
    private static final String DISPATCHING = "DISPATCHING";
    private static final String DISPATCH_COMPLETED = "COMPLETED";
    private static final String DISPATCH_FAILED = "FAILED";
    private static final Duration STALE_DISPATCH_AFTER = Duration.ofMinutes(2);
    private static final int RECOVERY_BATCH_SIZE = 100;

    private final InterviewSessionService sessionService;
    private final InterviewSessionMapper sessionMapper;
    private final InterviewMessageMapper messageMapper;
    private final InterviewReportMapper reportMapper;
    private final AiInterviewClient aiClient;
    private final ApiKeyService apiKeyService;
    private final SseEmitterManager emitterManager;
    private final ObjectMapper objectMapper;
    private final JudgeSubmitClient judgeSubmitClient;
    private final ReportMessageProducer reportProducer;

    /** 桥接并发上限（同时进行的 AI 流式桥接数），防止 ai-service 变慢时线程失控 */
    private static final int BRIDGE_THREADS = 32;
    /** 等待队列容量（会话串行化后，队列中每会话至多一个任务） */
    private static final int BRIDGE_QUEUE_CAPACITY = 256;
    /** 客户端断开后的取消宽限期：期内重连（刷新/换标签页）保留上游流 */
    private static final long DISCONNECT_GRACE_MS = 5000L;
    /** 老会话 config 缺 followupMax 时的默认值（与 ai-service 默认一致） */
    private static final int DEFAULT_FOLLOWUP_MAX = 2;

    /** 桥接线程池：有界 + 命名线程 + @PreDestroy 统一回收 */
    private final ThreadPoolExecutor bridgePool = new ThreadPoolExecutor(
            BRIDGE_THREADS, BRIDGE_THREADS, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(BRIDGE_QUEUE_CAPACITY),
            r -> {
                Thread t = new Thread(r, "sse-bridge");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());
    /** 断连宽限检查（单线程调度，不占用桥接线程） */
    private final ScheduledExecutorService disconnectScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "sse-disconnect");
                t.setDaemon(true);
                return t;
            });
    /** 每会话串行链尾：同一会话的 AI 调用与流消费严格按提交顺序执行 */
    private final Map<Long, CompletableFuture<Void>> sessionChain = new ConcurrentHashMap<>();
    /** 正在读取的上游 AI 流（会话串行化，至多一个；断连取消用） */
    private final Map<Long, InputStream> activeStreams = new ConcurrentHashMap<>();
    /** 主动取消上游的会话标记（区分正常中断与主动取消的日志/事件） */
    private final Set<Long> cancelledSessions = ConcurrentHashMap.newKeySet();

    public InterviewStreamService(InterviewSessionService sessionService,
                                   InterviewSessionMapper sessionMapper,
                                   InterviewMessageMapper messageMapper,
                                   InterviewReportMapper reportMapper,
                                   AiInterviewClient aiClient,
                                   ApiKeyService apiKeyService,
                                   SseEmitterManager emitterManager,
                                   ObjectMapper objectMapper,
                                   JudgeSubmitClient judgeSubmitClient,
                                   ReportMessageProducer reportProducer) {
        this.sessionService = sessionService;
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.reportMapper = reportMapper;
        this.aiClient = aiClient;
        this.apiKeyService = apiKeyService;
        this.emitterManager = emitterManager;
        this.objectMapper = objectMapper;
        this.judgeSubmitClient = judgeSubmitClient;
        this.reportProducer = reportProducer;
    }

    /**
     * GET /{id}/stream：注册 SSE 通道，立即返回 emitter（HTTP 200）。
     * 首次连接（status=0）触发 /start；断线重连按 /state 回放。
     */
    public SseEmitter openStream(long userId, long sessionId) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        // 断连回调：宽限期后仍无连接则取消上游 AI 流，避免空转烧 token
        SseEmitter emitter = emitterManager.register(sessionId,
                () -> scheduleDisconnectCheck(sessionId));

        if (session.getStatus() == InterviewSessionService.STATUS_FINISHED) {
            // 已结束：直接回放 final，前端展示历史
            emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
            emitter.complete();
            return emitter;
        }
        // 异步处理首次连接 / 断线重连（不阻塞 HTTP 返回）
        submitSerial(sessionId, () -> {
            try {
                if (session.getStatus() == InterviewSessionService.STATUS_CREATED) {
                    startInterview(userId, session);
                } else {
                    resumeStream(userId, session);
                }
            } catch (BizException e) {
                // 业务/配置错误（如未配置可用 AI Key）：透传真实原因并标记终态，前端不再退避重连
                log.error("session={} stream 初始化失败: {}", sessionId, e.getMessage());
                Map<String, Object> err = new HashMap<>();
                err.put("code", e.getCode());
                err.put("message", e.getMessage());
                err.put("terminal", true);
                emitterManager.send(sessionId, "error", err);
                emitterManager.complete(sessionId);
            } catch (Exception e) {
                log.error("session={} stream 初始化失败", sessionId, e);
                Map<String, Object> err = new HashMap<>();
                err.put("code", 50000);
                err.put("message", "面试通道初始化失败，请稍后重试");
                err.put("terminal", false);
                emitterManager.send(sessionId, "error", err);
                emitterManager.complete(sessionId);
            }
        });
        return emitter;
    }

    /* ---------------- 并发控制与生命周期 ---------------- */

    /**
     * 提交桥接任务：同一 session 严格串行（AI 图状态与消息顺序不被打乱），
     * 总并发受 bridgePool 上限约束，排队不占用线程。
     */
    private CompletableFuture<Void> submitSerial(long sessionId, Runnable task) {
        CompletableFuture<Void> next = sessionChain.compute(sessionId, (id, prev) -> {
            CompletableFuture<Void> base = prev == null
                    ? CompletableFuture.<Void>completedFuture(null) : prev;
            return base.exceptionally(ex -> null).thenRunAsync(task, bridgePool);
        });
        // 回调必须挂在 compute 之外：任务被拒绝时 future 立即完成，回调会在当前线程同步执行
        next.whenComplete((v, ex) -> {
            sessionChain.remove(sessionId, next);
            if (ex != null) {
                log.error("session={} 桥接任务执行失败", sessionId, ex);
                Throwable cause = ex instanceof CompletionException && ex.getCause() != null
                        ? ex.getCause() : ex;
                if (cause instanceof RejectedExecutionException) {
                    emitterManager.send(sessionId, "error",
                            Map.of("code", 50000, "message", "当前面试并发已满，请稍后重试",
                                    "terminal", true));
                    emitterManager.complete(sessionId);
                }
            }
        });
        return next;
    }

    /** 断连宽限检查：宽限期内重连（刷新/换标签页）不取消，仍无连接才关闭上游流 */
    private void scheduleDisconnectCheck(long sessionId) {
        try {
            disconnectScheduler.schedule(() -> {
                if (!emitterManager.isConnected(sessionId)) {
                    cancelActiveStream(sessionId);
                }
            }, DISCONNECT_GRACE_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // 应用关闭中，忽略
        }
    }

    /** 取消该会话正在读取的上游流：关闭 InputStream 让阻塞读立即返回，停止落库与 token 消耗 */
    private void cancelActiveStream(long sessionId) {
        InputStream body = activeStreams.get(sessionId);
        if (body == null) {
            return;
        }
        cancelledSessions.add(sessionId);
        try {
            body.close();
            log.info("session={} 客户端断开，取消上游 AI 流消费", sessionId);
        } catch (IOException e) {
            log.debug("session={} 关闭上游流失败: {}", sessionId, e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        disconnectScheduler.shutdownNow();
        // 先关闭上游流让阻塞读退出，再终止线程池
        activeStreams.values().forEach(stream -> {
            try {
                stream.close();
            } catch (IOException ignored) {
                // 关闭阶段忽略
            }
        });
        bridgePool.shutdownNow();
    }

    /**
     * POST /{id}/messages：按 (sessionId, requestId) 幂等落库，再异步桥接 ai-service。
     *
     * <p>同一 requestId 的断线重试返回原消息 ID；只有 PENDING/FAILED 消息会重新派发。
     * 若进程在落库后、调用 AI 前崩溃，启动恢复任务会扫描未完成消息并继续处理。</p>
     */
    public long sendMessage(long userId, long sessionId, String requestId, String content) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            throw new BizException(ErrorCode.CONFLICT, "面试不在进行中");
        }
        String clientRequestId = requestId == null ? "" : requestId.trim();
        if (clientRequestId.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "requestId 不能为空");
        }

        InterviewMessage existing = findRequestMessage(sessionId, clientRequestId);
        if (existing != null) {
            return reuseRequest(existing, content, session);
        }

        InterviewMessage userMsg = new InterviewMessage();
        userMsg.setSessionId(sessionId);
        userMsg.setRole(ROLE_USER);
        userMsg.setStage(session.getCurrentStage() == null ? "open" : session.getCurrentStage());
        userMsg.setContent(content);
        userMsg.setClientRequestId(clientRequestId);
        userMsg.setDispatchStatus(DISPATCH_PENDING);
        try {
            messageMapper.insert(userMsg);
        } catch (DuplicateKeyException e) {
            // 并发重试由唯一键兜底；返回先落库的那条消息。
            existing = findRequestMessage(sessionId, clientRequestId);
            if (existing == null) {
                throw e;
            }
            return reuseRequest(existing, content, session);
        }
        scheduleDispatch(userMsg, session);
        return userMsg.getId();
    }

    private long reuseRequest(InterviewMessage existing, String content, InterviewSession session) {
        if (!existing.getContent().equals(content)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(),
                    "requestId 已用于其他回答，请为新的回答生成新的 requestId");
        }
        if (DISPATCH_PENDING.equals(existing.getDispatchStatus())
                || DISPATCH_FAILED.equals(existing.getDispatchStatus())) {
            scheduleDispatch(existing, session);
        }
        return existing.getId();
    }

    private InterviewMessage findRequestMessage(long sessionId, String requestId) {
        return messageMapper.selectOne(new LambdaQueryWrapper<InterviewMessage>()
                .eq(InterviewMessage::getSessionId, sessionId)
                .eq(InterviewMessage::getClientRequestId, requestId)
                .last("LIMIT 1"));
    }

    /** 原子抢占 PENDING/FAILED 消息，保证并发重试只有一个桥接任务真正调用 AI。 */
    private void scheduleDispatch(InterviewMessage message, InterviewSession session) {
        LocalDateTime now = LocalDateTime.now();
        int claimed = messageMapper.update(null, new LambdaUpdateWrapper<InterviewMessage>()
                .eq(InterviewMessage::getId, message.getId())
                .in(InterviewMessage::getDispatchStatus, DISPATCH_PENDING, DISPATCH_FAILED)
                .set(InterviewMessage::getDispatchStatus, DISPATCHING)
                .set(InterviewMessage::getDispatchStartedAt, now));
        if (claimed == 0) {
            return;
        }
        message.setDispatchStatus(DISPATCHING);
        message.setDispatchStartedAt(now);

        // 同会话串行：上一条 AI 流结束后才发起下一条，保证消息顺序与图状态一致
        CompletableFuture<Void> future = submitSerial(session.getId(), () -> {
            try {
                KeyResolveVO key = resolveByok(session.getUserId());
                HttpResponse<java.io.InputStream> response = aiClient.message(
                        session.getThreadId(), message.getContent(), message.getClientRequestId(),
                        key, session.getUserId());
                bridgeStream(session.getId(), session.getCurrentStage(), response, message.getId());
            } catch (Exception e) {
                log.error("session={} requestId={} 消息桥接失败",
                        session.getId(), message.getClientRequestId(), e);
                markUserMessage(message.getId(), DISPATCH_FAILED);
                emitterManager.send(session.getId(), "error",
                        Map.of("code", 50000, "message", "AI 回复失败，请重试"));
            }
        });
        future.whenComplete((unused, ex) -> {
            if (ex != null) {
                markUserMessage(message.getId(), DISPATCH_FAILED);
            }
        });
    }

    /**
     * 单实例启动/运行期恢复：处理崩溃前已落库但未完成派发的回答。
     *
     * <p>先查 AI checkpoint 中持久化的 requestId：已处理则只回写状态；
     * 仍等待用户发言时才重新派发。DISPATCHING 需超过宽限期，避免与正常长回答竞争。</p>
     */
    @Scheduled(initialDelayString = "${interview.message-recovery.initial-delay-ms:15000}",
            fixedDelayString = "${interview.message-recovery.interval-ms:60000}")
    public void recoverPendingDispatches() {
        List<InterviewMessage> candidates = messageMapper.selectList(
                new LambdaQueryWrapper<InterviewMessage>()
                        .eq(InterviewMessage::getRole, ROLE_USER)
                        .isNotNull(InterviewMessage::getClientRequestId)
                        .in(InterviewMessage::getDispatchStatus, DISPATCH_PENDING, DISPATCHING)
                        .orderByAsc(InterviewMessage::getId)
                        .last("LIMIT " + RECOVERY_BATCH_SIZE));
        LocalDateTime staleBefore = LocalDateTime.now().minus(STALE_DISPATCH_AFTER);
        for (InterviewMessage message : candidates) {
            if (DISPATCHING.equals(message.getDispatchStatus())
                    && message.getDispatchStartedAt() != null
                    && message.getDispatchStartedAt().isAfter(staleBefore)) {
                continue;
            }
            if (activeStreams.containsKey(message.getSessionId())
                    || sessionChain.containsKey(message.getSessionId())) {
                continue;
            }
            try {
                recoverOne(message);
            } catch (Exception e) {
                log.warn("session={} requestId={} 恢复检查失败，下轮重试",
                        message.getSessionId(), message.getClientRequestId(), e);
            }
        }
    }

    private void recoverOne(InterviewMessage message) {
        InterviewSession session = sessionMapper.selectById(message.getSessionId());
        if (session == null || session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            markUserMessage(message.getId(), DISPATCH_FAILED);
            return;
        }
        Map<String, Object> state = extractData(aiClient.state(session.getThreadId(), session.getUserId()));
        if (processedMessageIds(state).contains(message.getClientRequestId())) {
            markUserMessage(message.getId(), DISPATCH_COMPLETED);
            return;
        }
        String waitingFor = String.valueOf(state.get("waitingFor"));
        if ("message".equals(waitingFor) || "closing_question".equals(waitingFor)) {
            scheduleDispatch(message, session);
            return;
        }
        if ("code".equals(waitingFor) || Boolean.TRUE.equals(state.get("finished"))) {
            // 图已经越过发言等待点，说明该回答已被处理；不能再向 /message 重放。
            markUserMessage(message.getId(), DISPATCH_COMPLETED);
            return;
        }
        log.info("session={} requestId={} 等待 AI checkpoint 收敛后再恢复",
                message.getSessionId(), message.getClientRequestId());
    }

    @SuppressWarnings("unchecked")
    private List<String> processedMessageIds(Map<String, Object> state) {
        Object value = state.get("processedMessageIds");
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    private void markUserMessage(long messageId, String status) {
        messageMapper.update(null, new LambdaUpdateWrapper<InterviewMessage>()
                .eq(InterviewMessage::getId, messageId)
                .set(InterviewMessage::getDispatchStatus, status)
                .set(InterviewMessage::getDispatchStartedAt, null));
    }

    /** POST /{id}/end：主动结束（进入收尾+final） */
    public void end(long userId, long sessionId) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() == InterviewSessionService.STATUS_FINISHED) {
            return;
        }
        submitSerial(sessionId, () -> {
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
     * 处理 POST /{id}/code-submit 代码提交。
     *
     * submit：代码消息落库（meta 存 submissionNo，代码先保存防丢失）
     * → 调 judge 服务提交（异步判题）→ SSE judge_update{PENDING} 提示判题中。
     * 图保持 interrupt 等待；judge.result 由 JudgeResultConsumer 消费回填。
     * skip：直接回填 action=skip（记 0 分，不调判题不落库）。
     */
    public void codeSubmit(long userId, long sessionId, CodeSubmitDTO dto) {
        InterviewSession session = sessionService.requireOwned(userId, sessionId);
        if (session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            throw new BizException(ErrorCode.CONFLICT, "面试不在进行中");
        }
        boolean skip = "skip".equals(dto.getAction());
        if (!skip && (dto.getCode() == null || dto.getCode().isBlank())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "提交代码不能为空");
        }
        if (!skip && dto.getQuestionId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "缺少题目 ID");
        }
        String clientRequestId = dto.getRequestId() == null ? "" : dto.getRequestId().trim();
        if (clientRequestId.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "requestId 不能为空");
        }
        InterviewMessage existing = findRequestMessage(sessionId, clientRequestId);
        if (existing != null) {
            reuseCodeSubmit(existing, clientRequestId, dto, skip);
            return;
        }

        Map<String, Object> body = new HashMap<>();
        if (skip) {
            body.put("action", "skip");
            submitSerial(sessionId, () -> {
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

        InterviewMessage codeMsg = new InterviewMessage();
        codeMsg.setSessionId(sessionId);
        codeMsg.setRole(ROLE_USER);
        codeMsg.setStage("coding");
        codeMsg.setClientRequestId(clientRequestId);
        codeMsg.setDispatchStatus(DISPATCH_COMPLETED);
        int lines = dto.getCode().split("\n", -1).length;
        codeMsg.setContent(String.format("（已提交代码 %s，%d 行，判题中…）", dto.getLanguage(), lines));
        Map<String, Object> meta = new HashMap<>();
        meta.put("type", "code_submit");
        meta.put("language", dto.getLanguage());
        meta.put("code", dto.getCode());
        meta.put("questionId", dto.getQuestionId());
        codeMsg.setMeta(JsonUtils.toJson(meta));
        try {
            messageMapper.insert(codeMsg);
        } catch (DuplicateKeyException e) {
            existing = findRequestMessage(sessionId, clientRequestId);
            if (existing == null) {
                throw e;
            }
            reuseCodeSubmit(existing, clientRequestId, dto, false);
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
            messageMapper.deleteById(codeMsg.getId());
            // 上游错误体仍是 R 结构，透传真实业务文案（如"算法题不存在"），避免笼统归为服务不可用
            throw new BizException(ErrorCode.JUDGE_SANDBOX_ERROR.getCode(),
                    upstreamMessage(e, "判题服务暂不可用，请稍后重试"));
        } catch (RuntimeException e) {
            messageMapper.deleteById(codeMsg.getId());
            throw e;
        }

        // 2. 判题任务已创建，回填提交号；幂等占位行此前已落库
        meta.put("submissionNo", submissionNo);
        codeMsg.setMeta(JsonUtils.toJson(meta));
        messageMapper.updateById(codeMsg);

        // 3. 通知前端判题中（judge_update：进度事件）
        emitterManager.send(sessionId, "judge_update",
                Map.of("submissionNo", submissionNo, "status", "PENDING",
                        "message", "判题中…"));
    }

    private void reuseCodeSubmit(InterviewMessage existing, String clientRequestId,
                                 CodeSubmitDTO dto, boolean skip) {
        Map<String, Object> meta = readMeta(existing);
        boolean sameRequest = !skip
                && "code_submit".equals(meta.get("type"))
                && dto.getLanguage().equals(String.valueOf(meta.get("language")))
                && dto.getCode().equals(String.valueOf(meta.get("code")))
                && String.valueOf(dto.getQuestionId()).equals(String.valueOf(meta.get("questionId")));
        if (!sameRequest) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(),
                    "requestId 已用于其他操作，请为新的代码提交生成新的 requestId");
        }
        log.info("code submit request reused, session={} requestId={} messageId={}",
                existing.getSessionId(), clientRequestId, existing.getId());
    }

    /**
     * judge.result 回填（由 JudgeResultConsumer 调用）：
     * 判题结果写回 code_submit 消息 meta → SSE judge_update 推结果
     * → ai-service /code-result 恢复图（AI 点评流式推送）。
     *
     * <p>judgeResult 结构（code/language 一并回填）：
     * {result, passedCases, totalCases, timeMs, memoryKb, error?, code, language}。</p>
     */
    public void resumeWithJudgeResult(JudgeResultEvent event) {
        long sessionId = event.getSessionId();
        InterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null || session.getStatus() != InterviewSessionService.STATUS_RUNNING) {
            log.warn("judge result 回填跳过：session={} 不存在或非进行中", sessionId);
            return;
        }
        // 防跨用户注入：判题提交人必须是会话所有者，否则丢弃（不推 SSE、不消耗对方 BYOK、不改会话状态）
        if (event.getUserId() == null || !session.getUserId().equals(event.getUserId())) {
            log.warn("judge result 回填跳过：submissionNo={} 提交人 userId={} 与 session={} 所有者 userId={} 不一致",
                    event.getSubmissionNo(), event.getUserId(), sessionId, session.getUserId());
            return;
        }

        // 1. 结果写回 code_submit 消息 meta（按 submissionNo 定位）
        InterviewMessage codeMsg = messageMapper.selectOne(new LambdaQueryWrapper<InterviewMessage>()
                .eq(InterviewMessage::getSessionId, sessionId)
                .eq(InterviewMessage::getRole, ROLE_USER)
                .like(InterviewMessage::getMeta, "\"" + event.getSubmissionNo() + "\"")
                .orderByDesc(InterviewMessage::getId)
                .last("LIMIT 1"));
        if (codeMsg == null) {
            log.warn("judge result 回填跳过：未找到 code_submit, session={} submissionNo={}",
                    sessionId, event.getSubmissionNo());
            return;
        }
        Map<String, Object> meta = readMeta(codeMsg);
        String code = String.valueOf(meta.getOrDefault("code", ""));
        String language = String.valueOf(meta.getOrDefault("language", "java"));
        if (meta.get("judgeResult") != null) {
            // offset 提交失败会重投同一条 judge.result；结果已落库时不再重复驱动 AI。
            log.info("judge result already applied, submissionNo={}, session={}",
                    event.getSubmissionNo(), sessionId);
            return;
        }
        meta.put("judgeResult", buildJudgeResult(event, null));
        InterviewMessage update = new InterviewMessage();
        update.setId(codeMsg.getId());
        update.setMeta(JsonUtils.toJson(meta));
        update.setContent(String.format("（已提交代码 %s，%s %d/%d）", language,
                event.getResult() == null ? "SE" : event.getResult(),
                event.getPassedCases() == null ? 0 : event.getPassedCases(),
                event.getTotalCases() == null ? 0 : event.getTotalCases()));
        messageMapper.updateById(update);

        // 2. SSE judge_update 推结果（前端展示用例通过情况）
        Map<String, Object> updateEvent = new HashMap<>();
        updateEvent.put("submissionNo", event.getSubmissionNo());
        updateEvent.put("status", event.getStatus());
        updateEvent.put("result", event.getResult());
        updateEvent.put("passedCases", event.getPassedCases());
        updateEvent.put("totalCases", event.getTotalCases());
        updateEvent.put("maxTimeMs", event.getMaxTimeMs());
        updateEvent.put("maxMemoryKb", event.getMaxMemoryKb());
        updateEvent.put("compileError", event.getCompileError());
        updateEvent.put("runtimeError", event.getRuntimeError());
        updateEvent.put("failedCase", event.getFailedCase());
        emitterManager.send(sessionId, "judge_update", updateEvent);

        // 3. 回填 ai-service 恢复图（AI 基于判题结果点评）
        Map<String, Object> body = new HashMap<>();
        body.put("action", "submit");
        body.put("judgeResult", buildJudgeResult(event, Map.of("code", code, "language", language)));
        submitSerial(sessionId, () -> {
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

    /** 首次连接（status=0）：CAS 置进行中后调 /start 产开场白（并发首连只有一个能启动） */
    private void startInterview(long userId, InterviewSession session) throws Exception {
        long sessionId = session.getId();
        // CAS：仅当会话仍为 CREATED 时置为 RUNNING，避免双标签页同时首连双启动
        int updated = sessionMapper.update(null, new LambdaUpdateWrapper<InterviewSession>()
                .eq(InterviewSession::getId, sessionId)
                .eq(InterviewSession::getStatus, InterviewSessionService.STATUS_CREATED)
                .set(InterviewSession::getStatus, InterviewSessionService.STATUS_RUNNING)
                .set(InterviewSession::getStartedAt, LocalDateTime.now()));
        if (updated == 0) {
            log.info("session={} 已被其他连接启动，跳过重复 /start", sessionId);
            return;
        }
        driveStart(userId, session, "open");
    }

    /** 调 ai-service /start 并桥接开场白（首次启动与断线 re-drive 共用） */
    private void driveStart(long userId, InterviewSession session, String initialStage) throws Exception {
        long sessionId = session.getId();
        Map<String, Object> body = buildStartBody(userId, session);
        KeyResolveVO key = resolveByok(userId);
        HttpResponse<java.io.InputStream> response = aiClient.start(body, key, userId);
        bridgeStream(sessionId, initialStage, response);
    }

    /** 组装 /start 请求（含组卷结果与简历上下文；老会话 config 缺键取默认值，防 Map.of NPE） */
    private Map<String, Object> buildStartBody(long userId, InterviewSession session) {
        Map<String, Object> config = sessionService.loadConfig(session);
        Map<String, Object> aiConfig = new HashMap<>();
        aiConfig.put("codingEnabled", Boolean.TRUE.equals(config.get("codingEnabled")));
        Object followupMax = config.get("followupMax");
        aiConfig.put("followupMax", followupMax == null ? DEFAULT_FOLLOWUP_MAX : followupMax);

        Map<String, Object> body = new HashMap<>();
        body.put("sessionId", session.getId());
        body.put("userId", userId);
        body.put("positionType", session.getPositionType());
        body.put("interviewType", session.getInterviewType());
        body.put("difficulty", session.getDifficulty());
        body.put("questionCount", session.getQuestionCount());
        body.put("resumeContext", config.get("resumeContext"));
        body.put("config", aiConfig);
        body.put("preselectedQuestions", config.get("preselectedQuestions"));
        return body;
    }

    /** 断线重连（status=1/3）：按 /state 回放摘要或 re-drive */
    private void resumeStream(long userId, InterviewSession session) throws Exception {
        long sessionId = session.getId();
        Map<String, Object> state;
        try {
            state = aiClient.state(session.getThreadId(), session.getUserId());
        } catch (HttpClientErrorException.NotFound e) {
            // Redis/checkpoint 丢失或上次 /start 失败：会话已标记进行中但 AI 侧无状态。
            // 这里按首次启动重新驱动，避免用户永远卡在“面试通道初始化失败”。
            log.warn("session={} AI 侧状态不存在，重新驱动 /start", sessionId);
            driveStart(userId, session, "open");
            return;
        }
        Map<String, Object> data = extractData(state);

        boolean finished = Boolean.TRUE.equals(data.get("finished"));
        String waitingFor = String.valueOf(data.get("waitingFor"));

        if (finished) {
            emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
            return;
        }
        if ("none".equals(waitingFor)) {
            // 节点中间卡住：调 /start re-drive（续跑语义）
            log.info("session={} 断线重连 re-drive", sessionId);
            driveStart(userId, session, session.getCurrentStage());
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
        bridgeStream(sessionId, initialStage, response, null);
    }

    private void bridgeStream(long sessionId, String initialStage,
                              HttpResponse<java.io.InputStream> response, Long userMessageId) {
        StringBuilder aiText = new StringBuilder();
        String stage = initialStage == null ? "open" : initialStage;
        String event = null;
        StringBuilder data = new StringBuilder();
        InputStream body = response.body();
        // 登记当前上游流：客户端断开时由 cancelActiveStream 关闭，终止阻塞读
        cancelledSessions.remove(sessionId);
        activeStreams.put(sessionId, body);

        try (var reader = new BufferedReader(
                new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim());
                } else if (line.isEmpty() && event != null) {
                    dispatchEvent(sessionId, event, data.toString(), aiText, stage, userMessageId);
                    if ("stage".equals(event)) {
                        stage = parseStage(data.toString(), stage);
                    }
                    event = null;
                    data.setLength(0);
                }
            }
        } catch (Exception e) {
            if (cancelledSessions.remove(sessionId)) {
                // 客户端断开主动取消：不算异常，不再回推 error
                log.info("session={} 上游 AI 流已按断连取消", sessionId);
                if (userMessageId != null) {
                    markUserMessage(userMessageId, DISPATCH_PENDING);
                }
            } else {
                log.error("session={} SSE 流消费中断", sessionId, e);
                if (userMessageId != null) {
                    markUserMessage(userMessageId, DISPATCH_PENDING);
                }
                emitterManager.send(sessionId, "error",
                        Map.of("code", 50100, "message", "AI 流式响应中断"));
            }
        } finally {
            activeStreams.remove(sessionId, body);
            // 清理可能残留的取消标记（取消与流自然结束并发时）
            cancelledSessions.remove(sessionId);
        }
    }

    private void dispatchEvent(long sessionId, String event, String dataJson,
                                StringBuilder aiText, String stage, Long userMessageId) {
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
                aiMsg.setMeta(JsonUtils.toJson(Map.of(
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
                    if (userMessageId != null) {
                        markUserMessage(userMessageId, DISPATCH_COMPLETED);
                    }
                }
                case "final" -> {
                    // 面试结束：status=2 + ended_at + 建报告占位（status=0，由报告消费者异步生成）
                    InterviewSession s = new InterviewSession();
                    s.setId(sessionId);
                    s.setStatus(InterviewSessionService.STATUS_FINISHED);
                    s.setEndedAt(LocalDateTime.now());
                    sessionMapper.updateById(s);
                    InterviewSession owner = sessionMapper.selectById(sessionId);
                    long ownerId = owner == null ? 0L : owner.getUserId();

                    // 占位行按 session 幂等：重复 final 不再撞 uk_session 把后续步骤整体吞掉
                    InterviewReport existing = reportMapper.selectOne(new LambdaQueryWrapper<InterviewReport>()
                            .eq(InterviewReport::getSessionId, sessionId)
                            .last("LIMIT 1"));
                    boolean created = false;
                    if (existing == null) {
                        InterviewReport report = new InterviewReport();
                        report.setSessionId(sessionId);
                        report.setUserId(ownerId);
                        report.setOverallScore(0);
                        report.setDimensionScores("{}");
                        report.setSummary("");
                        report.setStrengths("[]");
                        report.setWeaknesses("[]");
                        report.setSuggestions("[]");
                        report.setStatus(0);
                        report.setGenerationDispatchAttempts(0);
                        report.setGenerationNextAttemptAt(LocalDateTime.now());
                        report.setGenerationDispatchedAt(null);
                        try {
                            reportMapper.insert(report);
                            created = true;
                        } catch (DuplicateKeyException e) {
                            log.info("session={} 报告占位已被并发创建，跳过重复插入", sessionId);
                        }
                    } else {
                        log.info("session={} 报告占位已存在（status={}），跳过重复创建",
                                sessionId, existing.getStatus());
                    }
                    emitterManager.send(sessionId, "final", Map.of("reportStatus", "GENERATING"));
                    // 仅新建占位或上次生成失败（status=2）时发 Kafka，生成中/已完成不重复触发
                    boolean retryFailed = existing != null && Integer.valueOf(2).equals(existing.getStatus());
                    if (retryFailed) {
                        // 重新进入 outbox；即使本次 Kafka 失败，定时 relay 也会继续投递。
                        reportMapper.requeueGenerationRequest(sessionId, LocalDateTime.now());
                    }
                    if (created || retryFailed) {
                        reportProducer.sendReportGenerate(sessionId, ownerId, "interview-" + sessionId);
                    }
                }
                case "error" -> {
                    // LLM/Key 类业务错误标记终态：前端不再退避重连，改为引导检查模型配置
                    Map<String, Object> err = new HashMap<>(data);
                    Object code = data.get("code");
                    boolean terminal = code instanceof Number n
                            && (n.intValue() == 50100 || n.intValue() == 40000
                            || n.intValue() == 40100 || n.intValue() == 40300);
                    err.putIfAbsent("terminal", terminal);
                    if (userMessageId != null) {
                        markUserMessage(userMessageId,
                                terminal ? DISPATCH_FAILED : DISPATCH_PENDING);
                    }
                    emitterManager.send(sessionId, "error", err);
                }
                case "ping" -> emitterManager.send(sessionId, event, data);
                default -> emitterManager.send(sessionId, event, data);
            }
        } catch (Exception e) {
            log.error("session={} 事件 {} 处理失败: {}", sessionId, event, e.getMessage());
        }
    }

    /* ---------------- 辅助 ---------------- */

    /** 解析 BYOK 四要素（user 域 ApiKeyService 本地注入） */
    private KeyResolveVO resolveByok(long userId) {
        try {
            return apiKeyService.resolveDefault(userId);
        } catch (BizException e) {
            log.error("BYOK resolve 失败 userId={}: {}", userId, e.getMessage());
            throw new BizException(ErrorCode.LLM_UPSTREAM_ERROR.getCode(), "未配置可用 AI Key");
        }
    }

    /** 从上游 Feign 错误响应体提取 R.message，解析失败回退默认文案 */
    private String upstreamMessage(FeignException e, String fallback) {
        try {
            JsonNode node = objectMapper.readTree(e.contentUTF8());
            String message = node.path("message").asText(null);
            if (message != null && !message.isBlank()) {
                return message;
            }
        } catch (Exception ignored) {
            // 非 JSON 响应体，走默认文案
        }
        return fallback;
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

}
