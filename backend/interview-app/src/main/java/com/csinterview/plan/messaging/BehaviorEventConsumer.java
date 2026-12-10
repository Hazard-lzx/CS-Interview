package com.csinterview.plan.messaging;

import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.plan.service.MasteryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Kafka 消费：学习行为事件（plan.behavior.event，M9）。
 *
 * <p>question（QUIZ）/ interview（INTERVIEW）生产；judge 侧行为事件由
 * plan 消费 judge.result 自行生成（PlanJudgeResultConsumer）。显式指定
 * groupId=plan-service，与合并前的消费组保持一致，避免上线后
 * auto-offset-reset=earliest 重放历史事件造成重复计数。消息按 userId
 * 分区有序，逐条落库 + 更新掌握度；毒丸消息记录后跳过，不阻塞分区。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BehaviorEventConsumer {

    private final MasteryService masteryService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "plan.behavior.event", groupId = "plan-service")
    public void onBehaviorEvent(String message, Acknowledgment ack) {
        try {
            BehaviorEventMessage event = objectMapper.readValue(message, BehaviorEventMessage.class);
            if (event.getUserId() == null || event.getEventType() == null) {
                log.error("plan.behavior.event 缺少 userId/eventType, skip: {}", message);
                return;
            }
            masteryService.apply(event);
        } catch (Exception e) {
            // 行为事件属旁路数据：单条失败仅告警，继续消费
            log.error("plan.behavior.event 消费失败: {}", message, e);
        } finally {
            ack.acknowledge();
        }
    }
}
