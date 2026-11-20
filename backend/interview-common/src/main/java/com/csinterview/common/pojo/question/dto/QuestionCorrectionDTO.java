package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户提交题目纠错
 */
@Data
public class QuestionCorrectionDTO {

    @NotBlank(message = "纠错内容不能为空")
    @Size(max = 1024, message = "纠错内容过长")
    private String content;
}
