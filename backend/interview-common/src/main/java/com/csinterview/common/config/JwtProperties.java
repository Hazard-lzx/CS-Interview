package com.csinterview.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * JWT 配置（网关与 user 服务共享；密钥生产环境必须通过环境变量 JWT_SECRET 注入）
 */
@Data
@ConfigurationProperties(prefix = "jwt")
public class JwtProperties {

    /** HS256 签名密钥，长度 ≥ 32 字节，网关与签发服务必须一致 */
    private String secret;

    /** access token 有效期（默认 2h） */
    private Duration accessTtl = Duration.ofHours(2);

    /** refresh token 有效期（默认 7d） */
    private Duration refreshTtl = Duration.ofDays(7);
}
