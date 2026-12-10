package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Kafka 生产：面试行为事件（plan.behavior.event）。
 *
 * <p>报告回调成功（status=1）后按会话粒度发一条 INTERVIEW 事件
 * （kpId 为空，仅计入面试场次/平均分统计，不更新知识点掌握度）。
 * 行为事件属旁路数据，发送失败仅告警不影响报告落库主流程。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BehaviorEventProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public void sendInterviewEvent(long userId, long sessionId, Double overallScore) {
        BehaviorEventMessage msg = BehaviorEventMessage.interview(userId, sessionId, overallScore);
        msg.setEventKey("interview:" + sessionId);
        try {
            String payload = objectMapper.writeValueAsString(msg);
            kafkaTemplate.send("plan.behavior.event", String.valueOf(userId), payload);
        } catch (JsonProcessingException e) {
            log.error("INTERVIEW 行为事件序列化失败, sessionId={}", sessionId, e);
        } catch (Exception e) {
            log.warn("send plan.behavior.event failed, sessionId={}", sessionId, e);
        }
    }
}
