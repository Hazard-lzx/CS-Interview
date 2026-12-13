package com.csinterview.question.controller;

import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuizSubmitEssayDTO;
import com.csinterview.common.pojo.question.dto.QuizSubmitObjectiveDTO;
import com.csinterview.common.pojo.question.vo.ObjectiveSubmitVO;
import com.csinterview.common.pojo.question.vo.QuizEvaluationVO;
import com.csinterview.common.pojo.question.vo.QuizRecordVO;
import com.csinterview.common.pojo.question.vo.QuizStatsVO;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuizService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 刷题：提交判分、评分轮询、记录与统计。
 */
@RestController
@RequestMapping("/api/quiz")
@RequiredArgsConstructor
public class QuizController {

    private final QuizService quizService;
    private final CurrentUser currentUser;

    /** 提交选择题：同步判分。 */
    @PostMapping("/submit/objective")
    public R<ObjectiveSubmitVO> submitObjective(@Valid @RequestBody QuizSubmitObjectiveDTO dto) {
        return R.ok(quizService.submitObjective(currentUser.userId(), dto));
    }

    /** 提交简答题：异步 AI 评分，返回 evaluationId 供轮询。 */
    @PostMapping("/submit/essay")
    public R<QuizEvaluationVO> submitEssay(@Valid @RequestBody QuizSubmitEssayDTO dto) {
        return R.ok(quizService.submitEssay(currentUser.userId(), dto));
    }

    /** 轮询简答评分结果。 */
    @GetMapping("/evaluation/{id}")
    public R<QuizEvaluationVO> getEvaluation(@PathVariable Long id) {
        return R.ok(quizService.getEvaluation(currentUser.userId(), id));
    }

    /** 我的刷题记录分页。 */
    @GetMapping("/records")
    public R<PageResult<QuizRecordVO>> records(
            @RequestParam(required = false) Integer type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            PageParam pageParam) {
        return R.ok(quizService.myRecords(currentUser.userId(), type, start, end, pageParam));
    }

    /** 刷题统计：总量概览 + 按日趋势 + 知识点热度。 */
    @GetMapping("/stats")
    public R<QuizStatsVO> stats(@RequestParam(defaultValue = "30") int days) {
        int window = Math.min(365, Math.max(7, days));
        return R.ok(quizService.stats(currentUser.userId(), window));
    }
}
