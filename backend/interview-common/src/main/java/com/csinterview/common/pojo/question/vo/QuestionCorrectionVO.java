package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 纠错记录视图（用户端/管理端通用，管理端多处理人信息）
 */
@Data
public class QuestionCorrectionVO {

    private Long id;

    private Long questionId;

    private String questionTitle;

    private Long userId;

    private String content;

    /** 0待处理 1已采纳 2已驳回 */
    private Integer status;

    private Long handlerId;

    private String handleNote;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
