package com.csinterview.common.pojo.user.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 登录/刷新成功返回的双 Token
 */
@Data
@AllArgsConstructor
public class TokenVO {

    private String accessToken;

    private String refreshToken;
}
