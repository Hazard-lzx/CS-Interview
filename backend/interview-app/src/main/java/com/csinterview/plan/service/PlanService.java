package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.plan.entity.PlanItem;
import com.csinterview.common.pojo.plan.entity.StudyPlan;
import com.csinterview.common.pojo.plan.vo.PlanItemVO;
import com.csinterview.common.pojo.plan.vo.StudyPlanVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.plan.mapper.PlanItemMapper;
import com.csinterview.plan.mapper.StudyPlanMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 计划管理与打卡：列表 / 详情（计划项树）/ 打卡 / 删除。
 * 所有操作做归属校验（越权一律 40400，同 interview requireOwned 语义）。
 */
@Service
@RequiredArgsConstructor
public class PlanService {

    private final StudyPlanMapper planMapper;
    private final PlanItemMapper itemMapper;
    private final ObjectMapper objectMapper;

    /** 计划列表（含完成进度统计，不携带明细） */
    public List<StudyPlanVO> list(long userId) {
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getUserId, userId)
                .orderByDesc(StudyPlan::getId));
        if (plans.isEmpty()) {
            return List.of();
        }
        List<Long> planIds = plans.stream().map(StudyPlan::getId).toList();
        Map<Long, List<PlanItem>> itemsByPlan = itemMapper.selectList(
                        new LambdaQueryWrapper<PlanItem>().in(PlanItem::getPlanId, planIds))
                .stream().collect(Collectors.groupingBy(PlanItem::getPlanId));
        return plans.stream().map(plan -> toVO(plan,
                itemsByPlan.getOrDefault(plan.getId(), List.of()), false)).toList();
    }

    /** 计划详情（含计划项，按周/日排序） */
    public StudyPlanVO detail(long userId, long planId) {
        StudyPlan plan = requireOwned(userId, planId);
        List<PlanItem> items = itemMapper.selectList(new LambdaQueryWrapper<PlanItem>()
                .eq(PlanItem::getPlanId, planId)
                .orderByAsc(PlanItem::getWeekNo)
                .orderByAsc(PlanItem::getDayNo)
                .orderByAsc(PlanItem::getId));
        return toVO(plan, items, true);
    }

    /** 打卡：0 待办 ↔ 1 完成（幂等，重复打卡保持当前态并刷新时间） */
    public PlanItemVO checkItem(long userId, long planId, long itemId) {
        requireOwned(userId, planId);
        PlanItem item = itemMapper.selectById(itemId);
        if (item == null || !item.getPlanId().equals(planId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "计划项不存在");
        }
        boolean done = Integer.valueOf(1).equals(item.getStatus());
        if (!done) {
            item.setStatus(1);
            item.setCompletedAt(LocalDateTime.now());
            itemMapper.updateById(item);
        }
        PlanItemVO vo = new PlanItemVO();
        vo.setId(item.getId());
        vo.setWeekNo(item.getWeekNo());
        vo.setDayNo(item.getDayNo());
        vo.setContent(item.getContent());
        vo.setKpIds(parseIds(item.getKpIds()));
        vo.setResourceType(item.getResourceType());
        vo.setResourceId(item.getResourceId());
        vo.setStatus(item.getStatus());
        vo.setCompletedAt(item.getCompletedAt());
        return vo;
    }

    /** 硬删除：先清理计划项，再删计划；两步在同一事务内 */
    @Transactional
    public void delete(long userId, long planId) {
        requireOwned(userId, planId);
        itemMapper.delete(new LambdaQueryWrapper<PlanItem>()
                .eq(PlanItem::getPlanId, planId));
        planMapper.deleteById(planId);
    }

    /* ---------- 内部方法 ---------- */

    private StudyPlan requireOwned(long userId, long planId) {
        StudyPlan plan = planMapper.selectById(planId);
        if (plan == null || !plan.getUserId().equals(userId)) {
            // 越权与不存在统一 404，不泄露资源存在性
            throw new BizException(ErrorCode.NOT_FOUND, "计划不存在");
        }
        return plan;
    }

    private StudyPlanVO toVO(StudyPlan plan, List<PlanItem> items, boolean withItems) {
        StudyPlanVO vo = new StudyPlanVO();
        vo.setId(plan.getId());
        vo.setTitle(plan.getTitle());
        vo.setTargetPosition(plan.getTargetPosition());
        vo.setDeadline(plan.getDeadline());
        vo.setStatus(plan.getStatus());
        vo.setCreatedAt(plan.getCreatedAt());
        vo.setDoneItems(items.stream().filter(i -> Integer.valueOf(1).equals(i.getStatus())).count());
        vo.setTotalItems((long) items.size());
        if (withItems) {
            vo.setItems(items.stream().map(i -> {
                PlanItemVO iv = new PlanItemVO();
                iv.setId(i.getId());
                iv.setWeekNo(i.getWeekNo());
                iv.setDayNo(i.getDayNo());
                iv.setContent(i.getContent());
                iv.setKpIds(parseIds(i.getKpIds()));
                iv.setResourceType(i.getResourceType());
                iv.setResourceId(i.getResourceId());
                iv.setStatus(i.getStatus());
                iv.setCompletedAt(i.getCompletedAt());
                return iv;
            }).toList());
        }
        return vo;
    }

    private List<Long> parseIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Long>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }
}
