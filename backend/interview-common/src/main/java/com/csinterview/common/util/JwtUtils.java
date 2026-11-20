package com.csinterview.common.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;

/**
 * JWT 工具（jjwt 0.12.x API）
 * <p>双 Token 设计：access(2h) + refresh(7d)，claim "type" 区分，签名算法 HS256。
 * 密钥来自各服务环境变量，长度须 ≥ 32 字节。
 */
public final class JwtUtils {

    public static final String CLAIM_TYPE = "type";
    public static final String CLAIM_ROLE = "role";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private JwtUtils() {
    }

    /**
     * 生成 Token
     *
     * @param userId 用户 ID（subject）
     * @param role   角色（0学生 1管理员）
     * @param type   access / refresh
     * @param ttl    有效期
     * @param secret 签名密钥（≥32 字节）
     */
    public static String generate(Long userId, Integer role, String type, Duration ttl, String secret) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_TYPE, type)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key(secret))
                .compact();
    }

    /**
     * 解析并验签 Token
     *
     * @throws io.jsonwebtoken.JwtException          过期/签名不合法/格式错误
     * @throws IllegalArgumentException token 为空
     */
    public static Claims parse(String token, String secret) {
        return Jwts.parser()
                .verifyWith(key(secret))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private static SecretKey key(String secret) {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Token 指纹（SHA-256 hex）：登出/刷新轮换拉黑时的 Redis key 片段，
     * 避免在 Redis 中存储完整 Token 明文
     */
    public static String fingerprint(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 算法", e);
        }
    }
}
