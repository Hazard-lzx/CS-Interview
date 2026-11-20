package com.csinterview.question.controller;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuizSubmitEssayDTO;
import com.csinterview.common.pojo.question.dto.QuizSubmitObjectiveDTO;
import com.csinterview.common.pojo.question.vo.ObjectiveSubmitVO;
import com.csinterview.common.pojo.question.vo.QuizEvaluationVO;
import com.csinterview.common.pojo.question.vo.QuizRecordVO;
import com.csinterview.common.pojo.question.vo.QuizStatsVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuizService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 刷题：提交判分、评分轮询、记录与统计（docs/03-接口契约.md §2.2）
 */
@RestController
@RequestMapping("/api/quiz")
@RequiredArgsConstructor
public class QuizController {

    private final QuizService quizService;

    /** 提交选择题：同步判分 */
    @PostMapping("/submit/objective")
    public R<ObjectiveSubmitVO> submitObjective(@Valid @RequestBody QuizSubmitObjectiveDTO dto,
                                                @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        requireLogin(userId);
        return R.ok(quizService.submitObjective(userId, dto));
    }

    /** 提交简答题：异步 AI 评分，返回 evaluationId 供轮询 */
    @PostMapping("/submit/essay")
    public R<QuizEvaluationVO> submitEssay(@Valid @RequestBody QuizSubmitEssayDTO dto,
                                           @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        requireLogin(userId);
        return R.ok(quizService.submitEssay(userId, dto));
    }

    /** 轮询简答评分结果 */
    @GetMapping("/evaluation/{id}")
    public R<QuizEvaluationVO> getEvaluation(@PathVariable Long id,
                                             @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        requireLogin(userId);
        return R.ok(quizService.getEvaluation(userId, id));
    }

    /** 我的刷题记录分页 */
    @GetMapping("/records")
    public R<PageResult<QuizRecordVO>> records(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                               @RequestParam(required = false) Integer type,
                                               @RequestParam(required = false)
                                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                                               @RequestParam(required = false)
                                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                                               @RequestParam(defaultValue = "1") long pageNum,
                                               @RequestParam(defaultValue = "10") long pageSize) {
        requireLogin(userId);
        long page = Math.max(1, pageNum);
        int size = (int) Math.min(100, Math.max(1, pageSize));
        return R.ok(quizService.myRecords(userId, type, start, end, page, size));
    }

    /** 刷题统计：总量概览 + 按日趋势 + 知识点热力 */
    @GetMapping("/stats")
    public R<QuizStatsVO> stats(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                @RequestParam(defaultValue = "30") int days) {
        requireLogin(userId);
        int window = Math.min(365, Math.max(7, days));
        return R.ok(quizService.stats(userId, window));
    }

    private void requireLogin(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
    }
}
