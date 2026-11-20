package com.csinterview.common.pojo.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 计划项（M9）：按周组织，day_no 为空表示周内弹性任务。
 */
@Data
@TableName("plan_item")
public class PlanItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long planId;

    /** 第几周（1 起） */
    private Integer weekNo;

    /** 周内第几天（1-7），NULL=本周弹性 */
    private Integer dayNo;

    private String content;

    /** 关联知识点 id（JSON 数组） */
    private String kpIds;

    /** quiz / interview / review */
    private String resourceType;

    private Long resourceId;

    /** 0 待办 1 完成 */
    private Integer status;

    private LocalDateTime completedAt;
}
