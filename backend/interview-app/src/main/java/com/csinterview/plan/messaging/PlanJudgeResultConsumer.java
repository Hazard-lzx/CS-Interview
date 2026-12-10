package com.csinterview.plan.messaging;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.plan.service.MasteryService;
import com.csinterview.question.mapper.QuestionKpMapper;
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
 * 知识点时每个知识点一条。question 域 mapper 本地查询，失败时放弃该条
 * （明细缺失可接受，判题结果本身已由 judge_task 兜底）。</p>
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
        try {
            JudgeResultEvent event = objectMapper.readValue(message, JudgeResultEvent.class);
            // 仅处理已出结果的判题；无用户/题目归属的异常消息跳过
            if (!"FINISHED".equals(event.getStatus()) || event.getUserId() == null
                    || event.getQuestionId() == null) {
                return;
            }
            boolean accepted = "AC".equals(event.getResult());
            List<Long> kpIds = fetchKpIds(event.getQuestionId());
            if (kpIds.isEmpty()) {
                masteryService.apply(BehaviorEventMessage.judge(
                        event.getUserId(), null, event.getQuestionId(), accepted));
                return;
            }
            for (Long kpId : kpIds) {
                masteryService.apply(BehaviorEventMessage.judge(
                        event.getUserId(), kpId, event.getQuestionId(), accepted));
            }
        } catch (Exception e) {
            log.error("judge.result 生成行为事件失败: {}", message, e);
        } finally {
            ack.acknowledge();
        }
    }

    private List<Long> fetchKpIds(Long questionId) {
        try {
            return questionKpMapper.selectList(new LambdaQueryWrapper<QuestionKp>()
                            .eq(QuestionKp::getQuestionId, questionId))
                    .stream().map(QuestionKp::getKpId).toList();
        } catch (Exception e) {
            log.warn("题目知识点本地查询失败, questionId={}", questionId, e);
        }
        return List.of();
    }
}
