package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 提交简答题（异步 AI 评分，轮询取结果）
 */
@Data
public class QuizSubmitEssayDTO {

    @NotNull(message = "题目ID不能为空")
    private Long questionId;

    @NotBlank(message = "作答内容不能为空")
    @Size(max = 8000, message = "作答内容过长")
    private String answer;

    /** 作答耗时（毫秒，可选） */
    private Integer durationMs;
}
