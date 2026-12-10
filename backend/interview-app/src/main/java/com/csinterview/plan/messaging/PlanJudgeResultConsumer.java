package com.csinterview.plan.messaging;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.plan.service.MasteryService;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Kafka 消费：判题结果 → JUDGE 行为事件（judge.result，独立消费组 plan-service）。
 *
 * <p>与 interview 域 {@code JudgeResultConsumer} 类名刻意区分，避免合并单体后
 * 组件扫描产生同名 Bean。两者用不同消费组，保证同一条 judge.result 各自都能收到。
 * AC→score=100/correct=1，其余（WA/TLE/MLE/CE/SE）→0/0；题目挂多个
 * 知识点时每个知识点一条。失败抛出由 Kafka 重试，耗尽后进入 DLT。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlanJudgeResultConsumer {

    private final MasteryService masteryService;
    private final QuestionKpMapper questionKpMapper;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "judge.result", groupId = "plan-service")
    public void onJudgeResult(String message, Acknowledgment ack) {
        JudgeResultEvent event;
        try {
            event = objectMapper.readValue(message, JudgeResultEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("parse judge.result failed", e);
        }
        // 仅处理已出结果的判题；无用户/题目归属的异常消息直接确认跳过
        if (!"FINISHED".equals(event.getStatus()) || event.getUserId() == null
                || event.getQuestionId() == null) {
            ack.acknowledge();
            return;
        }
        boolean accepted = "AC".equals(event.getResult());
        List<Long> kpIds = fetchKpIds(event.getQuestionId());
        String sourceKey = event.getTaskId() != null
                ? event.getTaskId().toString() : event.getSubmissionNo();
        if (sourceKey == null || sourceKey.isBlank()) {
            throw new IllegalArgumentException("judge.result 缺少 taskId/submissionNo");
        }
        if (kpIds.isEmpty()) {
            BehaviorEventMessage msg = BehaviorEventMessage.judge(
                    event.getUserId(), null, event.getQuestionId(), accepted);
            msg.setEventKey("judge:" + sourceKey + ":none");
            masteryService.apply(msg);
        } else {
            for (Long kpId : kpIds) {
                BehaviorEventMessage msg = BehaviorEventMessage.judge(
                        event.getUserId(), kpId, event.getQuestionId(), accepted);
                msg.setEventKey("judge:" + sourceKey + ":" + kpId);
                masteryService.apply(msg);
            }
        }
        ack.acknowledge();
    }

    private List<Long> fetchKpIds(Long questionId) {
        return questionKpMapper.selectList(new LambdaQueryWrapper<QuestionKp>()
                        .eq(QuestionKp::getQuestionId, questionId))
                .stream().map(QuestionKp::getKpId).toList();
    }
}
