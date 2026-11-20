package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 注册请求
 */
@Data
public class RegisterDTO {

    @NotBlank
    @Pattern(regexp = "^[a-zA-Z0-9_]{3,32}$", message = "须为 3-32 位字母/数字/下划线")
    private String username;

    @NotBlank
    @Size(min = 6, max = 64)
    private String password;

    @Size(max = 32)
    private String nickname;
}
