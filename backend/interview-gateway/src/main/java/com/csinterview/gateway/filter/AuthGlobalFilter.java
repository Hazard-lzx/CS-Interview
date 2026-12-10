package com.csinterview.gateway.filter;

import com.csinterview.common.config.JwtProperties;
import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.common.util.JwtUtils;
import com.csinterview.gateway.support.ApiRoutes;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/**
 * 认证全局过滤器：
 * 1. 生成/透传 X-Trace-Id（响应头回写）
 * 2. 防伪造：清除外部传入的 X-User-Id / X-User-Role
 * 3. 白名单（register/login/refresh 精确路径，见 ApiRoutes）放行，其余校验 Bearer access token
 * 4. 校验通过后查 Redis 黑名单（登出/刷新轮换拉黑；Redis 异常 fail-closed，拒绝请求）
 * 5. 校验通过后向下游透传 X-User-Id / X-User-Role
 */
@Slf4j
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    private static final String BEARER_PREFIX = "Bearer ";

    /** 黑名单校验结果：UNAVAILABLE 与正常放行区分开，按 fail-closed 拒绝 */
    private enum BlacklistState {
        ACTIVE, REVOKED, UNAVAILABLE
    }

    private final JwtProperties jwtProperties;
    private final ObjectMapper objectMapper;
    private final ReactiveStringRedisTemplate redisTemplate;

    public AuthGlobalFilter(JwtProperties jwtProperties, ObjectMapper objectMapper,
                            ReactiveStringRedisTemplate redisTemplate) {
        this.jwtProperties = jwtProperties;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        // traceId：沿用上游值，否则生成
        String traceId = Optional.ofNullable(request.getHeaders().getFirst(CommonConstants.HEADER_TRACE_ID))
                .filter(s -> !s.isBlank())
                .orElseGet(() -> UUID.randomUUID().toString().replace("-", ""));

        // 清除外部伪造的内部透传头，写入 traceId 与客户端 IP（IP 维度登录锁定依赖）
        ServerWebExchange mutated = exchange.mutate()
                .request(r -> r.headers(h -> {
                    h.remove(CommonConstants.HEADER_USER_ID);
                    h.remove(CommonConstants.HEADER_USER_ROLE);
                    h.remove(CommonConstants.HEADER_CLIENT_IP);
                    h.set(CommonConstants.HEADER_TRACE_ID, traceId);
                    h.set(CommonConstants.HEADER_CLIENT_IP, clientIp(exchange));
                }))
                .build();
        mutated.getResponse().getHeaders().set(CommonConstants.HEADER_TRACE_ID, traceId);

        // 白名单放行
        if (ApiRoutes.isAuthWhitelist(path)) {
            return chain.filter(mutated);
        }

        // Bearer token 校验
        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return reject(mutated, ErrorCode.UNAUTHORIZED, HttpStatus.UNAUTHORIZED);
        }
        Claims claims;
        try {
            claims = JwtUtils.parse(authorization.substring(BEARER_PREFIX.length()), jwtProperties.getSecret());
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("JWT 校验失败 path={} reason={}", path, e.getMessage());
            return reject(mutated, ErrorCode.UNAUTHORIZED, HttpStatus.UNAUTHORIZED);
        }
        // 仅接受 access token（refresh token 不得访问业务接口）
        if (!JwtUtils.TYPE_ACCESS.equals(claims.get(JwtUtils.CLAIM_TYPE, String.class))) {
            return reject(mutated, ErrorCode.UNAUTHORIZED, HttpStatus.UNAUTHORIZED);
        }

        // 黑名单校验（登出/刷新轮换拉黑）；Redis 故障时 fail-closed，不放过已拉黑 Token
        String token = authorization.substring(BEARER_PREFIX.length());
        String blacklistKey = CommonConstants.AUTH_BLACKLIST_PREFIX + JwtUtils.fingerprint(token);
        return redisTemplate.hasKey(blacklistKey)
                .map(hit -> Boolean.TRUE.equals(hit) ? BlacklistState.REVOKED : BlacklistState.ACTIVE)
                .onErrorResume(e -> {
                    log.error("黑名单 Redis 异常，按 fail-closed 拒绝 path={} userId={} reason={}",
                            path, claims.getSubject(), e.getMessage());
                    return Mono.just(BlacklistState.UNAVAILABLE);
                })
                .flatMap(state -> {
                    if (state == BlacklistState.UNAVAILABLE) {
                        return reject(mutated, ErrorCode.INTERNAL_ERROR, HttpStatus.SERVICE_UNAVAILABLE);
                    }
                    if (state == BlacklistState.REVOKED) {
                        log.debug("Token 已拉黑 path={} userId={}", path, claims.getSubject());
                        return reject(mutated, ErrorCode.UNAUTHORIZED, HttpStatus.UNAUTHORIZED);
                    }
                    // 透传用户身份
                    String userId = claims.getSubject();
                    Object role = claims.get(JwtUtils.CLAIM_ROLE);
                    ServerWebExchange authenticated = mutated.mutate()
                            .request(r -> r.headers(h -> {
                                h.set(CommonConstants.HEADER_USER_ID, userId);
                                if (role != null) {
                                    h.set(CommonConstants.HEADER_USER_ROLE, String.valueOf(role));
                                }
                            }))
                            .build();
                    return chain.filter(authenticated);
                });
    }

    /**
     * 客户端真实 IP：X-Forwarded-For 第一段（前置 Nginx 覆盖写入）→ 兜底 TCP 对端。
     * 信任模型与 RateLimitGlobalFilter.clientIp 一致。
     */
    private String clientIp(ServerWebExchange exchange) {
        String xff = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    private Mono<Void> reject(ServerWebExchange exchange, ErrorCode errorCode, HttpStatus status) {        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(R.fail(errorCode));
        } catch (JsonProcessingException e) {
            body = ("{\"code\":" + errorCode.getCode() + ",\"message\":\"" + errorCode.getMessage() + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
