package com.csinterview.plan.messaging;

import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.plan.service.MasteryService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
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
 * 分区有序，逐条落库 + 更新掌握度；失败抛出由 Kafka 重试，耗尽后进入 DLT。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BehaviorEventConsumer {

    private final MasteryService masteryService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "plan.behavior.event", groupId = "plan-service")
    public void onBehaviorEvent(ConsumerRecord<String, String> record, Acknowledgment ack) {
        BehaviorEventMessage event;
        try {
            event = objectMapper.readValue(record.value(), BehaviorEventMessage.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("parse plan.behavior.event failed", e);
        }
        if (event.getUserId() == null || event.getEventType() == null) {
            throw new IllegalArgumentException("plan.behavior.event 缺少 userId/eventType");
        }
        if (event.getEventKey() == null || event.getEventKey().isBlank()) {
            // 兼容旧生产端：同一 Kafka 坐标重投仍能保证幂等。
            event.setEventKey("kafka:" + record.topic() + ":" + record.partition()
                    + ":" + record.offset());
        }
        masteryService.apply(event);
        ack.acknowledge();
    }
}
