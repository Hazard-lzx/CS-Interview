package com.csinterview.judge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.judge.dto.JudgeSubmitDTO;
import com.csinterview.common.pojo.judge.entity.JudgeTask;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.judge.config.KafkaTopicConfig;
import com.csinterview.judge.feign.QuestionInternalClient;
import com.csinterview.judge.mapper.JudgeTaskMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 判题提交/查询（POST /api/judge/submissions 等）。
 *
 * <p>提交即落库（status=0）+ 发 judge.task.submit，立即返回 submissionNo；
 * 结果异步经 judge.result 分发 + 前端轮询 GET /{submissionNo}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JudgeSubmitService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT);

    private final JudgeTaskMapper taskMapper;
    private final QuestionInternalClient questionClient;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final InternalTokenProperties internalTokenProperties;

    /** 提交：校验题目存在（Feign 轻校验）→ 落库 → 发 Kafka → 返回排队凭据 */
    public JudgeResultVO submit(long userId, JudgeSubmitDTO dto) {
        // 提交前轻校验题目为算法题且有用例（坏 questionId 立即 404，不等异步 SE）
        try {
            R<InternalQuestionCasesVO> r = questionClient.testCases(
                    dto.getQuestionId(), internalTokenProperties.getToken());
            if (r == null || !r.isOk() || r.getData() == null
                    || r.getData().getCases() == null || r.getData().getCases().isEmpty()) {
                throw new BizException(ErrorCode.NOT_FOUND, "算法题不存在或无测试用例");
            }
        } catch (FeignException e) {
            log.error("提交校验拉取题目失败 questionId={}: {}", dto.getQuestionId(), e.getMessage());
            // 上游已返回真实 HTTP status：404=题目不存在，其余（超时/5xx）=题库暂不可用
            if (e.status() == 404) {
                throw new BizException(ErrorCode.NOT_FOUND, "算法题不存在");
            }
            throw new BizException(ErrorCode.INTERNAL_ERROR, "题库服务暂时不可用，请稍后重试");
        }

        JudgeTask task = new JudgeTask();
        task.setSubmissionNo(newSubmissionNo());
        task.setUserId(userId);
        task.setQuestionId(dto.getQuestionId());
        task.setSessionId(dto.getSessionId());
        task.setLanguage(dto.getLanguage());
        task.setCode(dto.getCode());
        task.setStatus(JudgeTask.STATUS_PENDING);
        taskMapper.insert(task);

        sendTaskSubmit(task.getId());

        JudgeResultVO vo = new JudgeResultVO();
        vo.setSubmissionNo(task.getSubmissionNo());
        vo.setStatus("PENDING");
        return vo;
    }

    /** 查询判题结果（越权访问他人 submissionNo 返回 40400） */
    public JudgeResultVO getByNo(long userId, String submissionNo) {
        JudgeTask task = requireOwned(userId, submissionNo);
        return toVO(task);
    }

    /** 我的提交记录分页（selectCount + LIMIT 手动分页，项目未配分页拦截器；questionId/sessionId 可选过滤） */
    public PageResult<JudgeResultVO> mySubmissions(long userId, Long questionId, Long sessionId,
                                                   PageParam pageParam) {
        long offset = pageParam.getOffset();
        int size = (int) pageParam.getEffectivePageSize();
        LambdaQueryWrapper<JudgeTask> cond = new LambdaQueryWrapper<JudgeTask>()
                .eq(JudgeTask::getUserId, userId)
                .eq(questionId != null, JudgeTask::getQuestionId, questionId)
                .eq(sessionId != null, JudgeTask::getSessionId, sessionId);
        long total = taskMapper.selectCount(cond);
        List<JudgeResultVO> records = total == 0 ? List.of()
                : taskMapper.selectList(cond.orderByDesc(JudgeTask::getId)
                        .last("LIMIT " + offset + "," + size))
                        .stream().map(this::toVO).toList();
        return PageResult.of(total, records);
    }

    /* ---------------- 内部 ---------------- */

    private JudgeTask requireOwned(long userId, String submissionNo) {
        JudgeTask task = taskMapper.selectOne(new LambdaQueryWrapper<JudgeTask>()
                .eq(JudgeTask::getSubmissionNo, submissionNo)
                .last("LIMIT 1"));
        if (task == null || !task.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "提交记录不存在");
        }
        return task;
    }

    private void sendTaskSubmit(long taskId) {
        try {
            kafkaTemplate.send(KafkaTopicConfig.TOPIC_JUDGE_TASK_SUBMIT,
                    String.valueOf(taskId),
                    objectMapper.writeValueAsString(new TaskSubmitMessage(taskId)));
        } catch (Exception e) {
            // Kafka 不可达：任务停留排队态，用户可看到 PENDING；仅告警
            log.error("send judge.task.submit failed, taskId={}", taskId, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "判题队列暂不可用，请稍后重试");
        }
    }

    private JudgeResultVO toVO(JudgeTask task) {
        JudgeResultVO vo = new JudgeResultVO();
        vo.setSubmissionNo(task.getSubmissionNo());
        vo.setStatus(switch (task.getStatus()) {
            case JudgeTask.STATUS_PENDING -> "PENDING";
            case JudgeTask.STATUS_JUDGING -> "JUDGING";
            case JudgeTask.STATUS_FAILED -> "FAILED";
            default -> "FINISHED";
        });
        vo.setResult(task.getResult());
        vo.setPassedCases(task.getPassedCases());
        vo.setTotalCases(task.getTotalCases());
        vo.setMaxTimeMs(task.getMaxTimeMs());
        vo.setMaxMemoryKb(task.getMaxMemoryKb());
        vo.setCompileError(task.getCompileError());
        vo.setRuntimeError(task.getRuntimeError());
        vo.setFailedCase(parseFailedCase(task.getFailedCase(), task.getSubmissionNo()));
        return vo;
    }

    private Map<String, Object> parseFailedCase(String json, String submissionNo) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            log.warn("parse judge failedCase failed, submissionNo={}", submissionNo, e);
            return null;
        }
    }

    /** 对外编号：yyyyMMddHHmmss + 6 位随机 hex（示例 20261021_ab12cd） */
    private String newSubmissionNo() {
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return NO_FMT.format(LocalDateTime.now()) + "_" + random;
    }

    /** judge.task.submit 消息体（judge 服务内部自产自销） */
    private record TaskSubmitMessage(long taskId) {
    }
}
