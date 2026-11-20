package com.csinterview.common.pojo.plan.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDate;

/**
 * PUT /api/profile 请求体（M9）
 */
@Data
public class ProfileUpdateDTO {

    @NotBlank(message = "目标岗位不能为空")
    private String targetPosition;

    private LocalDate examDeadline;

    @Min(value = 1, message = "自评水平为 1-5")
    @Max(value = 5, message = "自评水平为 1-5")
    private Integer selfLevel;
}
