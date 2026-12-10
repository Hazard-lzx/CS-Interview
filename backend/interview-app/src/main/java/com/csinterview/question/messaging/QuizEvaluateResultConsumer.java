package com.csinterview.question.messaging;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.csinterview.common.pojo.question.entity.QuizRecord;
import com.csinterview.question.config.KafkaTopicConfig;
import com.csinterview.question.event.QuizEvaluateResult;
import com.csinterview.question.mapper.QuizRecordMapper;
import com.csinterview.question.service.WrongBookService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * 消费 ai.quiz.result（ai-service → question）：简答评分结果落库 + 错题本流转 + 行为事件
 *
 * <p>幂等：仅更新 score 仍为 NULL 的记录；毒丸消息（解析失败）记日志后跳过，避免无限重投。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuizEvaluateResultConsumer {

    private final QuizRecordMapper quizRecordMapper;
    private final WrongBookService wrongBookService;
    private final QuizMessageProducer messageProducer;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopicConfig.TOPIC_QUIZ_RESULT, groupId = "question-service")
    public void onResult(String payload, Acknowledgment ack) {
        QuizEvaluateResult result;
        try {
            result = objectMapper.readValue(payload, QuizEvaluateResult.class);
        } catch (Exception e) {
            // 毒丸消息：无法解析，跳过防止无限重投
            log.error("parse ai.quiz.result failed, skip. payload={}", payload, e);
            ack.acknowledge();
            return;
        }
        try {
            handle(result);
        } catch (Exception e) {
            // DB 等瞬时故障：不提交位移，等待重投
            log.error("handle ai.quiz.result failed, evaluationId={}", result.getEvaluationId(), e);
            return;
        }
        ack.acknowledge();
    }

    private void handle(QuizEvaluateResult result) {
        Long evaluationId = result.getEvaluationId();
        if (evaluationId == null) {
            log.warn("ai.quiz.result missing evaluationId, skip: {}", result);
            return;
        }
        QuizRecord record = quizRecordMapper.selectById(evaluationId);
        if (record == null) {
            log.warn("quiz_record not found for evaluationId={}, skip", evaluationId);
            return;
        }
        if (record.getScore() != null) {
            // 已处理过（消息重复投递），幂等跳过
            return;
        }
        if (result.failed()) {
            // 失败：ai_feedback 存 {"error": ...}，前端轮询得到 FAILED
            Map<String, Object> feedback = new HashMap<>();
            feedback.put("error", result.getError());
            int updated = quizRecordMapper.update(null, new LambdaUpdateWrapper<QuizRecord>()
                    .eq(QuizRecord::getId, evaluationId)
                    .isNull(QuizRecord::getScore)
                    .set(QuizRecord::getAiFeedback, toJson(feedback)));
            log.warn("quiz evaluation failed, evaluationId={}, error={}, updated={}",
                    evaluationId, result.getError(), updated);
            return;
        }
        // 成功：ai_feedback 存完整评分详情
        int score = result.getScore() == null ? 0 : result.getScore();
        Map<String, Object> feedback = new HashMap<>();
        feedback.put("verdict", result.getVerdict());
        feedback.put("keyPointsHit", result.getKeyPointsHit());
        feedback.put("keyPointsMissed", result.getKeyPointsMissed());
        feedback.put("suggestion", result.getSuggestion());
        feedback.put("errorTags", result.getErrorTags());
        int isCorrect = score >= 50 ? 1 : 0;
        int updated = quizRecordMapper.update(null, new LambdaUpdateWrapper<QuizRecord>()
                .eq(QuizRecord::getId, evaluationId)
                .isNull(QuizRecord::getScore)
                .set(QuizRecord::getScore, score)
                .set(QuizRecord::getIsCorrect, isCorrect)
                .set(QuizRecord::getAiFeedback, toJson(feedback)));
        if (updated == 0) {
            // 并发重复处理，另一条已落库
            return;
        }
        // 错题本流转：wrong(<50) 收录并打 AI 弱点标签，其余自动消灭
        Long userId = record.getUserId();
        Long questionId = record.getQuestionId();
        if (score < 50) {
            wrongBookService.upsertOnWrong(userId, questionId, result.getErrorTags());
        } else {
            wrongBookService.eliminateOnCorrect(userId, questionId);
        }
        // 行为事件（旁路）
        messageProducer.sendQuizBehaviorEvents(userId, questionId, isCorrect, (double) score);
        log.info("quiz evaluation done, evaluationId={} score={} verdict={}",
                evaluationId, score, result.getVerdict());
    }

    private String toJson(Map<String, Object> feedback) {
        try {
            return objectMapper.writeValueAsString(feedback);
        } catch (Exception e) {
            // Map 均为可序列化类型，理论不可达
            return StringUtils.hasText(String.valueOf(feedback.get("error"))) ? "{\"error\":\"serialize_failed\"}" : "{}";
        }
    }
}
