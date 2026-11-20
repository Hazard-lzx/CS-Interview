package com.csinterview.judge.messaging;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.judge.entity.JudgeTask;
import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.common.result.R;
import com.csinterview.judge.config.KafkaTopicConfig;
import com.csinterview.judge.core.JudgeEngine;
import com.csinterview.judge.feign.QuestionInternalClient;
import com.csinterview.judge.mapper.JudgeTaskMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Kafka 消费：判题任务执行（judge.task.submit → go-judge → judge.result，M8 核心）。
 *
 * <p>任何异常（沙箱不可达/用例拉取失败/执行异常）→ status=3 + result=SE，
 * 照常发 judge.result（interview 回填 SE → ai-service 静态点评降级，
 * 04 文档 §7 判题 SE 语义）——消费永不抛出，位移总是提交。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeTaskConsumer {

    private static final int DEFAULT_TIME_MS = 2000;
    private static final int DEFAULT_MEM_KB = 262144;

    private final JudgeTaskMapper taskMapper;
    private final JudgeEngine judgeEngine;
    private final QuestionInternalClient questionClient;
    private final JudgeResultProducer resultProducer;
    private final ObjectMapper objectMapper;

    @Value("${internal-token}")
    private String internalToken;

    @KafkaListener(topics = KafkaTopicConfig.TOPIC_JUDGE_TASK_SUBMIT)
    public void onTaskSubmit(String message, Acknowledgment ack) {
        long taskId = -1;
        try {
            JsonNode node = objectMapper.readTree(message);
            taskId = node.path("taskId").asLong(-1);
            if (taskId <= 0) {
                log.error("judge.task.submit 消息非法: {}", message);
                return;
            }
            execute(taskId);
        } catch (Exception e) {
            // 兜底：任务存在但执行链路异常 → SE（上面 execute 内部已处理大部分，这里双保险）
            log.error("judge task {} 消费异常", taskId, e);
            markFailed(taskId, "判题执行异常: " + e.getMessage());
        } finally {
            ack.acknowledge();
        }
    }

    private void execute(long taskId) {
        JudgeTask task = taskMapper.selectById(taskId);
        if (task == null || task.getStatus() != JudgeTask.STATUS_PENDING) {
            log.warn("judge task {} 不存在或非排队态，跳过", taskId);
            return;
        }
        // 1. 标记判题中
        JudgeTask judging = new JudgeTask();
        judging.setId(taskId);
        judging.setStatus(JudgeTask.STATUS_JUDGING);
        taskMapper.updateById(judging);

        // 2. 拉取题目限制 + 全量用例
        InternalQuestionCasesVO question;
        try {
            R<InternalQuestionCasesVO> r = questionClient.testCases(task.getQuestionId(), internalToken);
            if (r == null || !r.isOk() || r.getData() == null) {
                throw new BizException(40400, "题目或用例不存在");
            }
            question = r.getData();
        } catch (FeignException | BizException e) {
            log.error("task {} 拉取用例失败: {}", taskId, e.getMessage());
            markFailed(taskId, "题目用例获取失败");
            return;
        }

        // 3. 沙箱执行 + 判定
        JudgeEngine.Outcome outcome;
        try {
            outcome = judgeEngine.judge(task.getLanguage(), task.getCode(), question,
                    DEFAULT_TIME_MS, DEFAULT_MEM_KB);
        } catch (Exception e) {
            log.error("task {} 判题执行异常", taskId, e);
            markFailed(taskId, "判题沙箱不可用");
            return;
        }

        // 4. 落库 + 分发（SE 也走这里：outcome.result=SE）
        task.setStatus(JudgeTask.STATUS_FINISHED);
        task.setResult(outcome.getResult());
        task.setPassedCases(outcome.getPassedCases());
        task.setTotalCases(outcome.getTotalCases());
        task.setMaxTimeMs(outcome.getMaxTimeMs());
        task.setMaxMemoryKb(outcome.getMaxMemoryKb());
        task.setCompileError(outcome.getCompileError());
        task.setRuntimeError(outcome.getRuntimeError());
        finishAndPublish(task, outcome.getFailedCase());
    }

    /** 失败收尾：status=3 + result=SE + 分发（interview 侧 SE → AI 静态点评降级） */
    private void markFailed(long taskId, String reason) {
        JudgeTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        task.setStatus(JudgeTask.STATUS_FAILED);
        task.setResult("SE");
        task.setRuntimeError(reason);
        finishAndPublish(task, null);
    }

    private void finishAndPublish(JudgeTask task, Map<String, Object> failedCase) {
        task.setFinishedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        JudgeResultEvent event = new JudgeResultEvent();
        event.setTaskId(task.getId());
        event.setSubmissionNo(task.getSubmissionNo());
        event.setUserId(task.getUserId());
        event.setQuestionId(task.getQuestionId());
        event.setSessionId(task.getSessionId());
        event.setStatus(task.getStatus() == JudgeTask.STATUS_FAILED ? "FAILED" : "FINISHED");
        event.setResult(task.getResult());
        event.setPassedCases(task.getPassedCases());
        event.setTotalCases(task.getTotalCases());
        event.setMaxTimeMs(task.getMaxTimeMs());
        event.setMaxMemoryKb(task.getMaxMemoryKb());
        event.setCompileError(task.getCompileError());
        event.setRuntimeError(task.getRuntimeError());
        event.setFailedCase(failedCase);
        resultProducer.sendResult(event);

        log.info("judge task {} done: {}={}/{} {}ms {}KB",
                task.getId(), task.getResult(), task.getPassedCases(),
                task.getTotalCases(), task.getMaxTimeMs(), task.getMaxMemoryKb());
    }
}
