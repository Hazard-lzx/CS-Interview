package com.csinterview.common.pojo.plan.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 计划项 VO（M9）
 */
@Data
public class PlanItemVO {

    private Long id;

    private Integer weekNo;

    private Integer dayNo;

    private String content;

    private List<Long> kpIds;

    /** quiz / interview / review */
    private String resourceType;

    private Long resourceId;

    /** 0 待办 1 完成 */
    private Integer status;

    private LocalDateTime completedAt;
}
