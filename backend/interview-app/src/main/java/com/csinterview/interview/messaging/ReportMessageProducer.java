package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Kafka 生产：报告生成请求（ai.report.generate）。
 *
 * <p>interview_report 本身作为 outbox：status=0 且 generation_dispatched_at
 * 为空表示待投递。Kafka 确认后写确认时间；broker 长时间不可用时由定时 relay
 * 指数退避重投，应用重启后也会继续扫描。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportMessageProducer {

    public static final String TOPIC_REPORT_GENERATE = "ai.report.generate";
    private static final long SEND_TIMEOUT_SECONDS = 10L;
    private static final int RELAY_BATCH_SIZE = 50;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final InterviewReportMapper reportMapper;

    /**
     * final 事件后的即时尝试。失败不抛出，报告行保留待投递状态交给 relay。
     */
    public void sendReportGenerate(long sessionId, long userId, String threadId) {
        dispatch(sessionId, userId, threadId, 0);
    }

    /**
     * 扫描 outbox 并补发。单批处理限制避免 broker 故障时长时间占用调度线程。
     */
    @Scheduled(
            initialDelayString = "${interview.report.dispatch.initial-delay-ms:10000}",
            fixedDelayString = "${interview.report.dispatch.poll-interval-ms:10000}")
    public void relayPendingReports() {
        List<InterviewReport> pending;
        try {
            pending = reportMapper.selectPendingGenerationDispatches(
                    LocalDateTime.now(), RELAY_BATCH_SIZE);
        } catch (Exception e) {
            log.error("scan pending report dispatches failed", e);
            return;
        }
        for (InterviewReport report : pending) {
            if (report.getSessionId() == null || report.getUserId() == null
                    || report.getUserId() <= 0) {
                log.error("pending report has invalid owner, sessionId={}, userId={}",
                        report.getSessionId(), report.getUserId());
                continue;
            }
            dispatch(report.getSessionId(), report.getUserId(),
                    "interview-" + report.getSessionId(),
                    report.getGenerationDispatchAttempts() == null
                            ? 0 : report.getGenerationDispatchAttempts());
        }
    }

    private void dispatch(long sessionId, long userId, String threadId, int previousAttempts) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("userId", userId);
        payload.put("threadId", threadId);
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.error("report generate payload serialize failed, sessionId={}", sessionId, e);
            markFailed(sessionId, previousAttempts);
            return;
        }
        try {
            var result = kafkaTemplate
                    .send(TOPIC_REPORT_GENERATE, String.valueOf(sessionId), json)
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            reportMapper.markGenerationDispatched(sessionId, LocalDateTime.now());
            log.info("send ai.report.generate ok, sessionId={} partition={}",
                    sessionId, result == null || result.getRecordMetadata() == null
                            ? "?" : result.getRecordMetadata().partition());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            markFailed(sessionId, previousAttempts);
            log.warn("send ai.report.generate interrupted, sessionId={}", sessionId);
        } catch (Exception e) {
            // 保持 generation_dispatched_at=NULL，定时 relay 会继续重投。
            markFailed(sessionId, previousAttempts);
            log.warn("send ai.report.generate failed, queued for retry, sessionId={}",
                    sessionId, e);
        }
    }

    private void markFailed(long sessionId, int previousAttempts) {
        long delaySeconds = Math.min(300L, 5L * (1L << Math.min(previousAttempts, 6)));
        try {
            reportMapper.markGenerationDispatchFailed(
                    sessionId, LocalDateTime.now().plusSeconds(delaySeconds));
        } catch (Exception e) {
            log.error("record report dispatch failure failed, sessionId={}", sessionId, e);
        }
    }
}
