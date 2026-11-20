package com.csinterview.interview.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Kafka 生产：报告生成请求（ai.report.generate，03 文档 §6.3 第一方案）。
 *
 * <p>消息 Key 用 sessionId（同会话进同一分区有序）。fire-and-forget 发送：
 * final 事件的主流程（状态落库 + 前端通知）绝不因 Kafka 不可达而失败——
 * 报告停留在「生成中」，前端轮询提示稍后（M7 上下文包 §3.3 降级语义）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportMessageProducer {

    public static final String TOPIC_REPORT_GENERATE = "ai.report.generate";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    /** final 事件后发报告生成请求 {sessionId, userId, threadId}；失败仅告警不抛出 */
    public void sendReportGenerate(long sessionId, long userId, String threadId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("userId", userId);
        payload.put("threadId", threadId);
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.error("report generate payload serialize failed, sessionId={}", sessionId, e);
            return;
        }
        // 异步发送：Kafka 不可达时仅记录告警，不阻塞 SSE 桥接线程、不重试
        kafkaTemplate.send(TOPIC_REPORT_GENERATE, String.valueOf(sessionId), json)
                .whenComplete((r, e) -> {
                    if (e != null) {
                        log.warn("send ai.report.generate failed, sessionId={} (报告停留在生成中)",
                                sessionId, e);
                    } else {
                        log.info("send ai.report.generate ok, sessionId={} partition={}",
                                sessionId, r == null || r.getRecordMetadata() == null
                                        ? "?" : r.getRecordMetadata().partition());
                    }
                });
    }
}
