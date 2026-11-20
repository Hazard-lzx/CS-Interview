package com.csinterview.common.pojo.user.dto;

import lombok.Data;

/**
 * 登出请求：refreshToken 可选，传入则一并拉黑
 */
@Data
public class LogoutDTO {

    private String refreshToken;
}
