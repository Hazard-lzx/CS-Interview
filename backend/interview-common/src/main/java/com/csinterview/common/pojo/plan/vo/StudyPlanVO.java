package com.csinterview.common.pojo.plan.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 计划 VO（M9）：列表场景 items 为 null，详情场景携带计划项树。
 */
@Data
public class StudyPlanVO {

    private Long id;

    private String title;

    private String targetPosition;

    private LocalDate deadline;

    /** 1 进行中 2 已完成 0 已废弃 */
    private Integer status;

    private LocalDateTime createdAt;

    /** 完成项数（列表场景统计用） */
    private Long doneItems;

    /** 总项数（列表场景统计用） */
    private Long totalItems;

    /** 详情场景携带 */
    private List<PlanItemVO> items;
}
