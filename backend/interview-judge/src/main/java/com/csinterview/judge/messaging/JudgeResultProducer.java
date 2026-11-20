package com.csinterview.judge.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.judge.config.KafkaTopicConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Kafka 生产：判题结果分发（judge.result，03 文档 §6）。
 *
 * <p>消息 Key 用 sessionId（面试内提交，同会话进同一分区有序；
 * 刷题直刷 sessionId 为 null，Key 退化为 taskId 字符串）。
 * fire-and-forget：结果已落 judge_task（前端可轮询），Kafka 分发
 * 失败仅告警，不重试。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public void sendResult(JudgeResultEvent event) {
        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (Exception e) {
            log.error("judge result serialize failed, taskId={}", event.getTaskId(), e);
            return;
        }
        String key = event.getSessionId() != null
                ? String.valueOf(event.getSessionId())
                : String.valueOf(event.getTaskId());
        kafkaTemplate.send(KafkaTopicConfig.TOPIC_JUDGE_RESULT, key, json)
                .whenComplete((r, e) -> {
                    if (e != null) {
                        log.warn("send judge.result failed, taskId={} (结果已落库可轮询)",
                                event.getTaskId(), e);
                    } else {
                        log.info("send judge.result ok, submissionNo={} partition={}",
                                event.getSubmissionNo(),
                                r == null || r.getRecordMetadata() == null
                                        ? "?" : r.getRecordMetadata().partition());
                    }
                });
    }
}
