package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.interview.service.InterviewStreamService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Kafka 消费：判题结果回填面试流（judge.result）。
 *
 * <p>仅处理 sessionId 非空的消息（面试内提交）；刷题直刷（sessionId
 * 为 null）不属于面试流回填范围，其结果由前端轮询 judge_task 获取，
 * JUDGE 行为事件由 plan 域 PlanJudgeResultConsumer（独立消费组）自行生成。
 * 业务失败抛出由 Kafka 重试，耗尽后进入 DLT；成功后才 ack。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultConsumer {

    private final InterviewStreamService streamService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "judge.result", groupId = "interview-service")
    public void onJudgeResult(String message, Acknowledgment ack) {
        JudgeResultEvent event;
        try {
            event = objectMapper.readValue(message, JudgeResultEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("parse judge.result failed", e);
        }
        if (event.getSessionId() == null) {
            // 刷题直刷：不属于面试流回填范围
            ack.acknowledge();
            return;
        }
        streamService.resumeWithJudgeResult(event);
        ack.acknowledge();
    }
}
