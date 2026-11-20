package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 知识点掌握度快照（EMA + 时间衰减）。写入方为 plan 服务（M9），
 * question 服务只读（组卷弱项优先策略）。
 */
@Data
@TableName("mastery_snapshot")
public class MasterySnapshot {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long kpId;

    /** 0-1 掌握度，越低越弱 */
    private BigDecimal masteryScore;

    private BigDecimal correctRate;

    private Integer sampleCount;

    /** QUIZ/INTERVIEW/JUDGE 最近来源 */
    private String evidenceType;

    private LocalDateTime updatedAt;
}
