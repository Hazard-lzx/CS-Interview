package com.csinterview.gateway.filter;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.gateway.config.RateLimitProperties;
import com.csinterview.gateway.support.ApiRoutes;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 限流全局过滤器：Redis Lua 令牌桶（原子操作，时钟取 Redis TIME 避免应用时钟不一致）
 * <ul>
 *   <li>AI 相关接口（连通测试/面试）：默认 10 次/分钟/用户</li>
 *   <li>普通接口：默认 60 次/分钟/用户</li>
 *   <li>身份维度：已认证按 userId、白名单按 X-Client-IP（两者均由 Auth 过滤器透传）</li>
 *   <li>Redis 不可用时降级放行，不阻断业务</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    /**
     * 令牌桶 Lua 脚本
     * KEYS[1]=限流 key；ARGV: 容量、每秒补充速率、本次申请令牌数
     * 桶满容量起步（允许整窗配额一次用完），按时间流逝匀速回填，返回 1=放行 0=拒绝
     */
    private static final String TOKEN_BUCKET_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local requested = tonumber(ARGV[3])
            local t = redis.call('TIME')
            local now = t[1] * 1000 + math.floor(t[2] / 1000)
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local ts = tonumber(data[2])
            if tokens == nil then
                tokens = capacity
                ts = now
            end
            local delta = math.max(0, now - ts)
            tokens = math.min(capacity, tokens + delta * rate / 1000)
            local allowed = 0
            if tokens >= requested then
                tokens = tokens - requested
                allowed = 1
            end
            redis.call('HSET', key, 'tokens', tokens, 'ts', now)
            redis.call('PEXPIRE', key, math.ceil(capacity / rate * 2000))
            return allowed
            """;

    /** TOKEN_BUCKET_LUA 的编译产物：无状态、线程安全，所有实例共用一份 */
    private static final RedisScript<Long> TOKEN_BUCKET_SCRIPT = RedisScript.of(TOKEN_BUCKET_LUA, Long.class);

    private static final String CATEGORY_AI = "ai";
    private static final String CATEGORY_NORMAL = "normal";

    private final ReactiveStringRedisTemplate redisTemplate;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!properties.isEnabled()) {
            return chain.filter(exchange);
        }

        String path = exchange.getRequest().getURI().getPath();
        boolean ai = ApiRoutes.isAiRelated(path);
        String category = ai ? CATEGORY_AI : CATEGORY_NORMAL;
        int limit = ai ? properties.getAi() : properties.getNormal();

        // 身份：已认证按 userId；白名单（登录/注册/刷新）无 token，用认证阶段写入的 X-Client-IP
        // X-Client-IP 由 AuthGlobalFilter(order=-100) 无条件写入，正常必有值；
        // 缺失说明链路被改坏，退化 unknown 会共用桶，但 key 至少不会塌缩成 null
        String userId = exchange.getRequest().getHeaders().getFirst(CommonConstants.HEADER_USER_ID);
        String clientIp = exchange.getRequest().getHeaders().getFirst(CommonConstants.HEADER_CLIENT_IP);
        String identity = StringUtils.hasText(userId)
                ? userId
                : (StringUtils.hasText(clientIp) ? clientIp : "unknown");
        String key = "rl:" + category + ":" + identity;
        double ratePerSecond = (double) limit / properties.getWindowSeconds();

        // 注意：降级只包裹 Redis 调用本身；chain.filter 的下游异常（如 lb 503）不得被误判为 Redis 异常，
        // 否则会导致请求被重复转发
        return redisTemplate.execute(TOKEN_BUCKET_SCRIPT, List.of(key),
                        List.of(String.valueOf(limit), String.valueOf(ratePerSecond), "1"))
                .next()
                .onErrorResume(e -> {
                    log.warn("限流器 Redis 异常，降级放行 path={} reason={}", path, e.getMessage());
                    return Mono.just(1L);
                })
                .flatMap(allowed -> allowed == 1L
                        ? chain.filter(exchange)
                        : reject(exchange));
    }

    private Mono<Void> reject(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set("Retry-After", String.valueOf(properties.getWindowSeconds()));
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(R.fail(ErrorCode.RATE_LIMITED));
        } catch (JsonProcessingException e) {
            body = ("{\"code\":" + ErrorCode.RATE_LIMITED.getCode() + ",\"message\":\""
                    + ErrorCode.RATE_LIMITED.getMessage() + "\"}").getBytes(StandardCharsets.UTF_8);
        }
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    @Override
    public int getOrder() {
        // 位于认证(-100)之后，可按 userId 限流
        return -90;
    }
}
