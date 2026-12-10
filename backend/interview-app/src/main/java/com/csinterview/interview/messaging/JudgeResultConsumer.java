package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.interview.service.InterviewStreamService;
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
 * 消费异常仅告警不重试——judge_task 已落库，前端可经轮询兜底。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultConsumer {

    private final InterviewStreamService streamService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "judge.result", groupId = "interview-service")
    public void onJudgeResult(String message, Acknowledgment ack) {
        try {
            JudgeResultEvent event = objectMapper.readValue(message, JudgeResultEvent.class);
            if (event.getSessionId() == null) {
                // 刷题直刷：不属于面试流回填范围
                return;
            }
            streamService.resumeWithJudgeResult(event);
        } catch (Exception e) {
            log.error("judge.result 消费失败: {}", message, e);
        } finally {
            ack.acknowledge();
        }
    }
}
