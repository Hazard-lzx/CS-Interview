package com.csinterview.question.service;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuizSubmitEssayDTO;
import com.csinterview.common.pojo.question.dto.QuizSubmitObjectiveDTO;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionOption;
import com.csinterview.common.pojo.question.entity.QuizRecord;
import com.csinterview.common.pojo.question.vo.ObjectiveSubmitVO;
import com.csinterview.common.pojo.question.vo.QuizEvaluationVO;
import com.csinterview.common.pojo.question.vo.QuizRecordVO;
import com.csinterview.common.pojo.question.vo.QuizStatsVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.event.QuizEvaluateRequest;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionOptionMapper;
import com.csinterview.question.mapper.QuizRecordMapper;
import com.csinterview.question.messaging.QuizMessageProducer;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 刷题：选择题同步判分、简答异步 AI 评分（Kafka）、记录分页与统计
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuizService {

    /** 简答评分轮询超时：超过该时长仍无结果视为失败 */
    private static final int EVALUATION_TIMEOUT_MINUTES = 5;

    private final QuestionMapper questionMapper;
    private final QuestionOptionMapper optionMapper;
    private final QuizRecordMapper quizRecordMapper;
    private final WrongBookService wrongBookService;
    private final QuizMessageProducer messageProducer;
    private final ObjectMapper objectMapper;

    // ==================== 选择题：同步判分 ====================

    public ObjectiveSubmitVO submitObjective(Long userId, QuizSubmitObjectiveDTO dto) {
        Question q = requireOnlineQuestion(dto.getQuestionId());
        if (q.getType() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该题不是选择题");
        }
        List<QuestionOption> options = optionMapper.selectList(
                new LambdaQueryWrapper<QuestionOption>().eq(QuestionOption::getQuestionId, q.getId()));
        if (options.isEmpty()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "该题缺少选项数据");
        }
        String submitted = dto.getOptionKey().trim().toUpperCase();
        boolean keyExists = options.stream().anyMatch(o -> o.getOptionKey().equals(submitted));
        if (!keyExists) {
            throw new BizException(ErrorCode.BAD_REQUEST, "选项不存在：" + submitted);
        }
        String correctKey = options.stream()
                .filter(o -> o.getIsCorrect() != null && o.getIsCorrect() == 1)
                .map(QuestionOption::getOptionKey).findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.INTERNAL_ERROR, "该题缺少正确答案配置"));
        boolean isCorrect = submitted.equals(correctKey);
        if (!StringUtils.hasText(dto.getClientRequestId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "clientRequestId 不能为空");
        }
        String clientRequestId = dto.getClientRequestId().trim();
        QuizRecord existing = findObjectiveRecord(userId, clientRequestId);
        if (existing != null) {
            return reuseObjectiveResult(existing, q, submitted, correctKey);
        }

        QuizRecord record = new QuizRecord();
        record.setUserId(userId);
        record.setQuestionId(q.getId());
        record.setAnswerContent(submitted);
        record.setIsCorrect(isCorrect ? 1 : 0);
        record.setDurationMs(dto.getDurationMs());
        record.setClientRequestId(clientRequestId);
        try {
            quizRecordMapper.insert(record);
        } catch (DuplicateKeyException e) {
            existing = findObjectiveRecord(userId, clientRequestId);
            if (existing == null) {
                throw e;
            }
            return reuseObjectiveResult(existing, q, submitted, correctKey);
        }

        // 错题本流转：错 → 收录；对 → 自动消灭已有错题
        if (isCorrect) {
            wrongBookService.eliminateOnCorrect(userId, q.getId());
        } else {
            wrongBookService.upsertOnWrong(userId, q.getId(), null);
        }
        // 行为事件（旁路，失败不影响判分）
        messageProducer.sendQuizBehaviorEvents(
                userId, q.getId(), isCorrect ? 1 : 0, isCorrect ? 100.0 : 0.0, record.getId());

        return toObjectiveVO(record, q, correctKey);
    }

    private QuizRecord findObjectiveRecord(Long userId, String clientRequestId) {
        return quizRecordMapper.selectOne(new LambdaQueryWrapper<QuizRecord>()
                .eq(QuizRecord::getUserId, userId)
                .eq(QuizRecord::getClientRequestId, clientRequestId)
                .last("LIMIT 1"));
    }

    private ObjectiveSubmitVO reuseObjectiveResult(QuizRecord record, Question question,
                                                   String submitted, String correctKey) {
        if (!record.getQuestionId().equals(question.getId())
                || !submitted.equals(record.getAnswerContent())) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "clientRequestId 已用于其他答案，请为新答案生成新的 clientRequestId");
        }
        return toObjectiveVO(record, question, correctKey);
    }

    private ObjectiveSubmitVO toObjectiveVO(QuizRecord record, Question question, String correctKey) {
        ObjectiveSubmitVO vo = new ObjectiveSubmitVO();
        vo.setRecordId(record.getId());
        vo.setIsCorrect(Integer.valueOf(1).equals(record.getIsCorrect()));
        vo.setCorrectOptionKey(correctKey);
        vo.setAnalysis(question.getAnalysis());
        return vo;
    }

    // ==================== 简答：异步 AI 评分 ====================

    public QuizEvaluationVO submitEssay(Long userId, QuizSubmitEssayDTO dto) {
        Question q = requireOnlineQuestion(dto.getQuestionId());
        if (q.getType() != 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该题不是简答题");
        }
        if (!StringUtils.hasText(q.getAnswer())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该题缺少标准要点，暂不支持AI评分");
        }
        QuizRecord record = new QuizRecord();
        record.setUserId(userId);
        record.setQuestionId(q.getId());
        record.setAnswerContent(dto.getAnswer());
        record.setDurationMs(dto.getDurationMs());
        quizRecordMapper.insert(record);

        // 发评分请求；失败回滚刚插入的记录，避免前端轮询到永远 PENDING 的孤儿记录
        try {
            messageProducer.sendEvaluateRequest(QuizEvaluateRequest.of(
                    record.getId(), userId, q.getId(), q.getTitle(), q.getAnswer(), dto.getAnswer()));
        } catch (BizException e) {
            quizRecordMapper.deleteById(record.getId());
            throw e;
        }
        QuizEvaluationVO vo = new QuizEvaluationVO();
        vo.setEvaluationId(record.getId());
        vo.setStatus("PENDING");
        return vo;
    }

    /** 轮询评分结果：PENDING / DONE / FAILED */
    public QuizEvaluationVO getEvaluation(Long userId, Long evaluationId) {
        QuizRecord r = quizRecordMapper.selectById(evaluationId);
        if (r == null || !r.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "评分记录不存在");
        }
        QuizEvaluationVO vo = new QuizEvaluationVO();
        vo.setEvaluationId(r.getId());
        if (r.getScore() != null) {
            vo.setStatus("DONE");
            vo.setScore(r.getScore());
            fillAiFeedback(vo, r.getAiFeedback());
            return vo;
        }
        if (r.getAiFeedback() != null) {
            // 失败标记：ai_feedback 存 {"error": ...}
            vo.setStatus("FAILED");
            fillAiFeedback(vo, r.getAiFeedback());
            return vo;
        }
        if (r.getCreatedAt() != null
                && r.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(EVALUATION_TIMEOUT_MINUTES))) {
            vo.setStatus("FAILED");
            vo.setError("评分超时，请重试");
            return vo;
        }
        vo.setStatus("PENDING");
        return vo;
    }

    private void fillAiFeedback(QuizEvaluationVO vo, String aiFeedback) {
        if (!StringUtils.hasText(aiFeedback)) {
            return;
        }
        try {
            Map<?, ?> map = objectMapper.readValue(aiFeedback, Map.class);
            Object verdict = map.get("verdict");
            Object suggestion = map.get("suggestion");
            Object error = map.get("error");
            if (verdict != null) {
                vo.setVerdict(String.valueOf(verdict));
            }
            if (suggestion != null) {
                vo.setSuggestion(String.valueOf(suggestion));
            }
            if (error != null) {
                vo.setError(String.valueOf(error));
            }
            vo.setKeyPointsHit(stringList(map.get("keyPointsHit")));
            vo.setKeyPointsMissed(stringList(map.get("keyPointsMissed")));
            vo.setErrorTags(stringList(map.get("errorTags")));
        } catch (Exception e) {
            log.warn("parse ai_feedback failed, recordId={}", vo.getEvaluationId(), e);
        }
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    // ==================== 记录与统计 ====================

    public PageResult<QuizRecordVO> myRecords(Long userId, Integer type, LocalDate start, LocalDate end,
                                              PageParam pageParam) {
        LocalDateTime startAt = start == null ? null : start.atStartOfDay();
        LocalDateTime endAt = end == null ? null : end.atTime(23, 59, 59);
        long total = quizRecordMapper.countRecordsPage(userId, type, startAt, endAt);
        if (total == 0) {
            return PageResult.empty();
        }
        List<QuizRecord> rows = quizRecordMapper.selectRecordsPage(userId, type, startAt, endAt,
                pageParam.getOffset(), (int) pageParam.getEffectivePageSize());
        Map<Long, Question> questions = rows.stream()
                .map(QuizRecord::getQuestionId).distinct().toList()
                .stream().collect(Collectors.toMap(id -> id, id -> questionMapper.selectById(id)));
        return PageResult.of(total, rows.stream().map(r -> {
            QuizRecordVO vo = new QuizRecordVO();
            vo.setId(r.getId());
            vo.setQuestionId(r.getQuestionId());
            Question q = questions.get(r.getQuestionId());
            vo.setQuestionTitle(q == null ? "（原题已删除）" : q.getTitle());
            vo.setType(q == null ? null : q.getType());
            // 简答评分 ID 即记录 ID（提交简答时以 record.id 作为 evaluationId）
            vo.setEvaluationId(q != null && q.getType() == 2 ? r.getId() : null);
            vo.setAnswerContent(r.getAnswerContent());
            vo.setIsCorrect(r.getIsCorrect() == null ? null : r.getIsCorrect() == 1);
            vo.setScore(r.getScore());
            vo.setDurationMs(r.getDurationMs());
            vo.setCreatedAt(r.getCreatedAt());
            return vo;
        }).toList());
    }

    public QuizStatsVO stats(Long userId, int days) {
        QuizStatsVO vo = new QuizStatsVO();
        List<Map<String, Object>> overall = quizRecordMapper.selectOverall(userId);
        Map<String, Object> o = overall.isEmpty() ? new HashMap<>() : overall.get(0);
        long cnt = ((Number) o.getOrDefault("cnt", 0)).longValue();
        long ok = o.get("ok") == null ? 0 : ((Number) o.get("ok")).longValue();
        long judged = o.get("judged") == null ? 0 : ((Number) o.get("judged")).longValue();
        vo.setTotalQuestions(cnt);
        vo.setTotalDays(((Number) o.getOrDefault("days", 0)).longValue());
        vo.setCorrectRate(judged == 0 ? null : (double) ok / judged);

        vo.setDaily(quizRecordMapper.selectDailyStats(userId,
                        LocalDateTime.now().minusDays(days - 1L).toLocalDate().atStartOfDay()).stream()
                .map(row -> {
                    QuizStatsVO.DailyItem item = new QuizStatsVO.DailyItem();
                    item.setDate(String.valueOf(row.get("d")));
                    long c = ((Number) row.get("cnt")).longValue();
                    long k = row.get("ok") == null ? 0 : ((Number) row.get("ok")).longValue();
                    item.setCount(c);
                    item.setCorrectCount(k);
                    item.setCorrectRate(c == 0 ? null : (double) k / c);
                    return item;
                }).toList());

        vo.setKpHeat(quizRecordMapper.selectKpHeat(userId).stream()
                .map(row -> {
                    QuizStatsVO.KpHeatItem item = new QuizStatsVO.KpHeatItem();
                    item.setKpId(((Number) row.get("kpId")).longValue());
                    item.setKpName(String.valueOf(row.get("kpName")));
                    long c = ((Number) row.get("cnt")).longValue();
                    long k = row.get("ok") == null ? 0 : ((Number) row.get("ok")).longValue();
                    item.setCount(c);
                    item.setCorrectCount(k);
                    item.setCorrectRate(c == 0 ? null : (double) k / c);
                    return item;
                }).toList());
        return vo;
    }

    private Question requireOnlineQuestion(Long questionId) {
        Question q = questionMapper.selectById(questionId);
        if (q == null || q.getStatus() == null || q.getStatus() != 1) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在或已下架");
        }
        return q;
    }
}
