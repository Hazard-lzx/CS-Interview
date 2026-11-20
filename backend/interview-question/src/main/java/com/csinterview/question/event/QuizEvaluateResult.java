package com.csinterview.question.event;

import lombok.Data;

import java.util.List;

/**
 * Topic ai.quiz.result 载荷（ai-service → question）：简答评分结果
 */
@Data
public class QuizEvaluateResult {

    /** quiz_record.id */
    private Long evaluationId;

    private Long userId;

    private Long questionId;

    /** 0-100，失败时为 null */
    private Integer score;

    /** correct(≥80) / partial(50-79) / wrong(<50) */
    private String verdict;

    private List<String> keyPointsHit;

    private List<String> keyPointsMissed;

    private String suggestion;

    /** AI 弱点标签（概念不清/边界遗漏/复杂度超标/语法错误） */
    private List<String> errorTags;

    /** 失败原因（非 null 表示评分失败） */
    private String error;

    public boolean failed() {
        return error != null;
    }
}
