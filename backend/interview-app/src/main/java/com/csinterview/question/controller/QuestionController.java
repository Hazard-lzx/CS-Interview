package com.csinterview.question.controller;

import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuestionQueryDTO;
import com.csinterview.common.pojo.question.vo.QuestionDetailVO;
import com.csinterview.common.pojo.question.vo.QuestionListVO;
import com.csinterview.common.pojo.question.vo.RandomQuestionVO;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuestionQueryService;
import com.csinterview.question.service.QuestionRandomService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 题目检索
 */
@RestController
@RequestMapping("/api/questions")
@RequiredArgsConstructor
public class QuestionController {

    private final QuestionQueryService questionQueryService;
    private final QuestionRandomService questionRandomService;

    /**
     * 题目详情：选择题含选项不含答案，算法题含示例用例
     */
    @GetMapping("/{id}")
    public R<QuestionDetailVO> detail(@PathVariable Long id) {
        return R.ok(questionQueryService.detail(id));
    }

    /**
     * 组合检索：type/difficulty/positionType/kpId 精确过滤 + keyword 全文（title/content/知识点名）
     */
    @GetMapping("/search")
    public R<PageResult<QuestionListVO>> search(QuestionQueryDTO query) {
        return R.ok(questionQueryService.search(query));
    }

    /**
     * 组卷抽题：简历技能加权 + 弱项优先 + 随机补齐，均自动降级
     */
    @GetMapping("/random")
    public R<List<RandomQuestionVO>> random(@RequestParam Integer type,
                                            @RequestParam(required = false) String positionType,
                                            @RequestParam(required = false) Integer difficulty,
                                            @RequestParam(required = false) Long kpId,
                                            @RequestParam(defaultValue = "5") Integer count,
                                            @RequestParam(required = false) String excludeIds,
                                            @RequestParam(required = false) Long userId,
                                            @RequestParam(required = false) Double weakRatio,
                                            @RequestParam(required = false) String skills,
                                            @RequestParam(required = false) Double boostRatio,
                                            @RequestHeader(value = "X-User-Id", required = false) Long headerUserId) {
        int effectiveCount = Math.min(Math.max(count, 1), 20);
        // 网关透传身份优先，避免前端传任意 userId
        Long effectiveUserId = headerUserId != null ? headerUserId : userId;
        return R.ok(questionRandomService.random(type, positionType, difficulty, kpId, effectiveCount,
                excludeIds, effectiveUserId, weakRatio, skills, boostRatio));
    }
}
