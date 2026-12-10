package com.csinterview.question.controller;

import com.csinterview.common.pojo.question.vo.KnowledgePointTreeNodeVO;
import com.csinterview.common.result.R;
import com.csinterview.question.service.KnowledgePointService;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识点树查询
 */
@RestController
@RequestMapping("/api/kp")
@RequiredArgsConstructor
@Validated
public class KnowledgePointController {

    private final KnowledgePointService knowledgePointService;

    /**
     * 岗位知识点树（模块 → 知识点，两级及以上）
     */
    @GetMapping("/tree")
    public R<List<KnowledgePointTreeNodeVO>> tree(
            @RequestParam @NotBlank(message = "岗位方向不能为空") String positionType) {
        return R.ok(knowledgePointService.tree(positionType));
    }
}
