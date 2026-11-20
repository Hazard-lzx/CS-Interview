package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;

/**
 * 简答评分轮询结果：status = PENDING / DONE / FAILED
 */
@Data
public class QuizEvaluationVO {

    /** 即 quiz_record.id，提交时返回给前端用于轮询 */
    private Long evaluationId;

    private String status;

    /** AI 评分 0-100（DONE 时返回） */
    private Integer score;

    /** correct(≥80) / partial(50-79) / wrong(<50) */
    private String verdict;

    private List<String> keyPointsHit;

    private List<String> keyPointsMissed;

    private String suggestion;

    /** AI 弱点标签（概念不清/边界遗漏/复杂度超标/语法错误） */
    private List<String> errorTags;

    /** FAILED 时的失败原因 */
    private String error;
}
