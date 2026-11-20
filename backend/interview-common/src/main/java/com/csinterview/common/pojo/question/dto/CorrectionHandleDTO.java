package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理端处理纠错
 */
@Data
public class CorrectionHandleDTO {

    /** 1已采纳 2已驳回 */
    @NotNull(message = "处理结果不能为空")
    @Min(value = 1, message = "处理结果非法")
    @Max(value = 2, message = "处理结果非法")
    private Integer status;

    @Size(max = 512, message = "处理备注过长")
    private String handleNote;
}
