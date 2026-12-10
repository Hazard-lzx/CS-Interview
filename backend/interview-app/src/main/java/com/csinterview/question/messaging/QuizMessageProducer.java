package com.csinterview.question.messaging;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.config.KafkaTopicConfig;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.question.event.QuizEvaluateRequest;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Kafka 生产：简答评分请求（ai.quiz.evaluate）+ 刷题行为事件（plan.behavior.event）
 *
 * <p>消息 Key 统一用 userId：同用户消息进同一分区保证有序。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuizMessageProducer {

    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final QuestionKpMapper questionKpMapper;

    /** 发送简答评分请求（同步等待确认，失败由调用方回滚记录） */
    public void sendEvaluateRequest(QuizEvaluateRequest request) {
        String payload = toJson(request, "quizEvaluateRequest");
        String key = String.valueOf(request.getUserId());
        try {
            kafkaTemplate.send(KafkaTopicConfig.TOPIC_QUIZ_EVALUATE, key, payload)
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("send ai.quiz.evaluate interrupted, evaluationId={}", request.getEvaluationId(), e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "评分任务提交失败，请稍后重试");
        } catch (Exception e) {
            // KafkaTemplate 可能抛 KafkaException（如 topic 元数据超时）或 get() 的执行异常，统一转换
            log.error("send ai.quiz.evaluate failed, evaluationId={}", request.getEvaluationId(), e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "评分任务提交失败，请稍后重试");
        }
    }

    /**
     * 发送刷题行为事件（eventType=QUIZ）：题目挂多个知识点时每 kp 一条，无知识点发一条 kpId=null。
     * 行为事件属于旁路数据，发送失败仅告警不影响主流程。
     */
    public void sendQuizBehaviorEvents(Long userId, Long questionId, Integer correct,
                                       Double score, Long recordId) {
        List<Long> kpIds = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().eq(QuestionKp::getQuestionId, questionId))
                .stream().map(QuestionKp::getKpId).toList();
        if (kpIds.isEmpty()) {
            BehaviorEventMessage msg =
                    BehaviorEventMessage.quiz(userId, null, questionId, score, correct);
            msg.setEventKey("quiz:" + recordId + ":none");
            doSend(userId, msg);
            return;
        }
        for (Long kpId : kpIds) {
            BehaviorEventMessage msg =
                    BehaviorEventMessage.quiz(userId, kpId, questionId, score, correct);
            msg.setEventKey("quiz:" + recordId + ":" + kpId);
            doSend(userId, msg);
        }
    }

    private void doSend(Long userId, BehaviorEventMessage message) {
        String payload = toJson(message, "behaviorEvent");
        try {
            kafkaTemplate.send(KafkaTopicConfig.TOPIC_BEHAVIOR_EVENT, String.valueOf(userId), payload);
        } catch (Exception e) {
            log.warn("send plan.behavior.event failed, userId={} questionId={}",
                    userId, message.getQuestionId(), e);
        }
    }

    private String toJson(Object obj, String what) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("serialize " + what + " failed", e);
        }
    }
}
