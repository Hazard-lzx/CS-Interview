package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试历史列表项
 */
@Data
public class InterviewSessionVO {

    private Long sessionId;

    private String positionType;

    private String interviewType;

    private Integer difficulty;

    private Integer questionCount;

    /** 0待开始 1进行中 2已结束 3中断可恢复 */
    private Integer status;

    private String currentStage;

    /** 报告总分（报告完成时才有值） */
    private Integer overallScore;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;

    private LocalDateTime createdAt;
}
