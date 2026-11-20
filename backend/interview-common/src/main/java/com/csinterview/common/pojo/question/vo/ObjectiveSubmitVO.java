package com.csinterview.common.pojo.question.vo;

import lombok.Data;

/**
 * 选择题判分结果（同步返回，无论对错都回显正确答案与解析）
 */
@Data
public class ObjectiveSubmitVO {

    /** 本次刷题记录 ID */
    private Long recordId;

    private Boolean isCorrect;

    /** 正确选项 key */
    private String correctOptionKey;

    /** 题目解析 */
    private String analysis;
}
