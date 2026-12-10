package com.csinterview.judge.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.judge.config.KafkaTopicConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Kafka 生产：判题结果分发（judge.result）。
 *
 * <p>消息 Key 用 sessionId（面试内提交，同会话进同一分区有序；
 * 刷题直刷 sessionId 为 null，Key 退化为 taskId 字符串）。
 * 同步等待 broker ack，有限重试失败后抛回消费者：原 offset 不提交，
 * 重投时从 judge_task 的完成态重新发布。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultProducer {

    private static final int SEND_ATTEMPTS = 3;
    private static final long SEND_TIMEOUT_SECONDS = 10L;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public void sendResult(JudgeResultEvent event) {
        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "judge result serialize failed, taskId=" + event.getTaskId(), e);
        }
        String key = event.getSessionId() != null
                ? String.valueOf(event.getSessionId())
                : String.valueOf(event.getTaskId());
        Exception last = null;
        for (int attempt = 1; attempt <= SEND_ATTEMPTS; attempt++) {
            try {
                var result = kafkaTemplate
                        .send(KafkaTopicConfig.TOPIC_JUDGE_RESULT, key, json)
                        .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                log.info("send judge.result ok, submissionNo={} partition={}",
                        event.getSubmissionNo(),
                        result == null || result.getRecordMetadata() == null
                                ? "?" : result.getRecordMetadata().partition());
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("send judge.result interrupted", e);
            } catch (Exception e) {
                last = e;
                log.warn("send judge.result failed, taskId={}, attempt={}/{}",
                        event.getTaskId(), attempt, SEND_ATTEMPTS, e);
                if (attempt < SEND_ATTEMPTS) {
                    try {
                        Thread.sleep(500L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("send judge.result interrupted", interrupted);
                    }
                }
            }
        }
        throw new IllegalStateException(
                "send judge.result failed after retries, taskId=" + event.getTaskId(), last);
    }
}
