package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 错题复习打卡：true 已掌握（消灭）/ false 仍不会（错误数+1）
 */
@Data
public class WrongBookReviewDTO {

    @NotNull(message = "复习结果不能为空")
    private Boolean result;
}
