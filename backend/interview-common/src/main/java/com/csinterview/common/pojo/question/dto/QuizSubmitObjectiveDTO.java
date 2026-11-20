package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 提交选择题（同步判分）
 */
@Data
public class QuizSubmitObjectiveDTO {

    @NotNull(message = "题目ID不能为空")
    private Long questionId;

    /** 所选选项 A/B/C/D */
    @NotBlank(message = "选项不能为空")
    private String optionKey;

    /** 作答耗时（毫秒，可选） */
    private Integer durationMs;
}
