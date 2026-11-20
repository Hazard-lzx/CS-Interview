package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 刷新 Token 请求
 */
@Data
public class RefreshDTO {

    @NotBlank
    private String refreshToken;
}
