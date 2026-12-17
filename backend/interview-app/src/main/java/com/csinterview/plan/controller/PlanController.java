package com.csinterview.plan.controller;

import com.csinterview.common.pojo.plan.vo.PlanItemVO;
import com.csinterview.common.pojo.plan.vo.StudyPlanVO;
import com.csinterview.common.result.R;
import com.csinterview.plan.service.PlanGenerateService;
import com.csinterview.plan.service.PlanService;
import com.csinterview.user.support.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学习计划：generate 异步触发（LLM 生成，失败降级规则模板），
 * 前端轮询列表获取生成结果。
 */
@RestController
@RequestMapping("/api/plans")
@RequiredArgsConstructor
public class PlanController {

    private final PlanGenerateService generateService;
    private final PlanService planService;
    private final CurrentUser currentUser;

    /** 触发生成新周计划（异步，立即返回）；weeks 默认 4，范围 1-12 */
    @PostMapping("/generate")
    public R<Void> generate(@RequestParam(defaultValue = "4") int weeks) {
        generateService.generateAsync(currentUser.userId(),
                Math.max(1, Math.min(12, weeks)));
        return R.ok();
    }

    /** 获取用户学习计划列表 */
    @GetMapping
    public R<List<StudyPlanVO>> list() {
        return R.ok(planService.list(currentUser.userId()));
    }

    /** 获取用户学习计划详情 */
    @GetMapping("/{id}")
    public R<StudyPlanVO> detail(@PathVariable("id") long id) {
        return R.ok(planService.detail(currentUser.userId(), id));
    }

    /** 打卡：0 待办 ↔ 1 完成（幂等，重复打卡保持当前态并刷新时间） */
    @PostMapping("/{id}/items/{itemId}/check")
    public R<PlanItemVO> check(@PathVariable("id") long id, @PathVariable("itemId") long itemId) {
        return R.ok(planService.checkItem(currentUser.userId(), id, itemId));
    }

    /** 删除计划（硬删除，连同计划项一起清理） */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable("id") long id) {
        planService.delete(currentUser.userId(), id);
        return R.ok();
    }
}
