package com.csinterview.common.pojo.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学习计划（M9）：LLM 生成（失败降级为规则模板），weak_kp_ids 记录生成时弱项快照。
 */
@Data
@TableName("study_plan")
public class StudyPlan {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String title;

    private String targetPosition;

    private LocalDate deadline;

    /** 生成时的弱项知识点 id 快照（JSON 数组） */
    private String weakKpIds;

    /** 1 进行中 2 已完成 0 已废弃 */
    private Integer status;

    private LocalDateTime createdAt;
}
