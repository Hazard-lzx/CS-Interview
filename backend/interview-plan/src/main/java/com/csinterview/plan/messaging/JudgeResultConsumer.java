package com.csinterview.plan.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.plan.feign.QuestionInternalClient;
import com.csinterview.plan.service.MasteryService;
import com.csinterview.common.result.R;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Kafka 消费：判题结果 → JUDGE 行为事件（judge.result，M9）。
 *
 * <p>docs/01-总体设计.md §4.3：plan 消费 judge.result 生成行为事件。
 * AC→score=100/correct=1，其余（WA/TLE/MLE/CE/SE）→0/0；题目挂多个
 * 知识点时每个知识点一条。question 服务不可达时放弃该条（明细缺失可
 * 接受，判题结果本身已由 judge_task 兜底）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultConsumer {

    private final MasteryService masteryService;
    private final QuestionInternalClient questionClient;
    private final ObjectMapper objectMapper;

    @Value("${internal-token}")
    private String internalToken;

    @KafkaListener(topics = "judge.result")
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
            R<List<Long>> resp = questionClient.questionKpIds(questionId, internalToken);
            if (resp.getCode() == 0 && resp.getData() != null) {
                return resp.getData();
            }
        } catch (Exception e) {
            log.warn("question internal kp-ids 调用失败, questionId={}", questionId, e);
        }
        return List.of();
    }
}
