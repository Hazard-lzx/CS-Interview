package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 题目纠错：用户提交，管理员处理
 */
@Data
@TableName("question_correction")
public class QuestionCorrection {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_ADOPTED = 1;
    public static final int STATUS_REJECTED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long questionId;

    private Long userId;

    /** 纠错描述 */
    private String content;

    /** 0待处理 1已采纳 2已驳回 */
    private Integer status;

    /** 处理人 */
    private Long handlerId;

    /** 处理备注 */
    private String handleNote;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
