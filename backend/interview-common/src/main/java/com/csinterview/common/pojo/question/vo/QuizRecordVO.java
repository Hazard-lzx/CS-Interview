package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 我的刷题记录项
 */
@Data
public class QuizRecordVO {

    private Long id;

    private Long questionId;

    private String questionTitle;

    /** 1选择 2简答 3算法 */
    private Integer type;

    /** 选择: 选项key / 简答: 作答文本 */
    private String answerContent;

    /** null=未判定（简答评分中） */
    private Boolean isCorrect;

    /** 简答 AI 评分 0-100 */
    private Integer score;

    private Integer durationMs;

    private LocalDateTime createdAt;
}
