package com.csinterview.user.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.csinterview.common.config.JwtProperties;
import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.LoginDTO;
import com.csinterview.common.pojo.user.dto.RefreshDTO;
import com.csinterview.common.pojo.user.dto.RegisterDTO;
import com.csinterview.common.pojo.user.entity.User;
import com.csinterview.common.pojo.user.vo.TokenVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.util.JwtUtils;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import com.csinterview.user.mapper.UserMapper;

import java.time.Duration;
import java.time.Instant;

/**
 * 认证：注册 / 登录 / 刷新（轮换）/ 登出（Redis 黑名单）
 */
@Slf4j
@Service
public class AuthService {

    /**
     * 登录失败锁定（双维度，防"锁号器"单维度攻击）：
     * - username 维度：失败达阈值锁定；TTL 指数退避（30s 起，每多失败一次翻倍，封顶 15min），
     *   爆破节奏被迫持续拉长。key 只含用户名，不泄露账号存在性。
     * - IP 维度：10 分钟窗口内 20 次失败锁 10 分钟（阈值放宽适配 NAT 出口多人共享）。
     *   成功登录只清 username 维度——IP 维度清零可被攻击者用自己账号的合法登录"清洗"计数。
     */
    private static final int LOGIN_MAX_FAILURES = 5;
    private static final long LOGIN_BACKOFF_BASE_SECONDS = 30;
    private static final Duration LOGIN_LOCK_CAP = Duration.ofMinutes(15);
    private static final int IP_MAX_FAILURES = 20;
    private static final Duration IP_FAILURE_WINDOW = Duration.ofMinutes(10);
    private static final String LOGIN_FAIL_USER_PREFIX = "auth:login:fail:u:";
    private static final String LOGIN_FAIL_IP_PREFIX = "auth:login:fail:ip:";

    /**
     * 不存在用户时用于等成本校验的哑哈希：与真实用户一样跑一次 BCrypt，
     * 消除「用户不存在响应明显更快」的时序枚举（启动时生成，不硬编码）
     */
    private static final String DUMMY_PASSWORD_HASH =
            new BCryptPasswordEncoder().encode("cs-interview-dummy-password");

    private final UserMapper userMapper;
    private final JwtProperties jwtProperties;
    private final StringRedisTemplate redisTemplate;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(UserMapper userMapper, JwtProperties jwtProperties, StringRedisTemplate redisTemplate) {
        this.userMapper = userMapper;
        this.jwtProperties = jwtProperties;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 注册，返回新用户 ID
     */
    public long register(RegisterDTO dto) {
        Long exists = userMapper.selectCount(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, dto.getUsername()));
        if (exists != null && exists > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "用户名已被注册");
        }
        User user = new User();
        user.setUsername(dto.getUsername());
        user.setPasswordHash(passwordEncoder.encode(dto.getPassword()));
        user.setNickname(StringUtils.hasText(dto.getNickname()) ? dto.getNickname() : dto.getUsername());
        user.setRole(CommonConstants.ROLE_STUDENT);
        user.setStatus(1);
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "用户名已被注册");
        }
        log.info("用户注册成功 userId={} username={}", user.getId(), user.getUsername());
        return user.getId();
    }

    /**
     * 登录，签发双 Token
     */
    public TokenVO login(LoginDTO dto, String clientIp) {
        String ip = StringUtils.hasText(clientIp) ? clientIp : "unknown";
        // 失败锁定检查放在最前：username / IP 双维度任一超限即拒绝
        requireNotLocked(dto.getUsername(), ip);

        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, dto.getUsername()));
        if (user == null) {
            // 不存在用户也跑一次等成本 BCrypt，消除时序差异（防用户枚举）
            passwordEncoder.matches(dto.getPassword(), DUMMY_PASSWORD_HASH);
            recordLoginFailure(dto.getUsername(), ip);
            // 统一口径，不暴露用户是否存在
            throw new BizException(ErrorCode.UNAUTHORIZED.getCode(), "用户名或密码错误");
        }
        if (!passwordEncoder.matches(dto.getPassword(), user.getPasswordHash())) {
            recordLoginFailure(dto.getUsername(), ip);
            throw new BizException(ErrorCode.UNAUTHORIZED.getCode(), "用户名或密码错误");
        }
        // 登录成功只清 username 维度（IP 维度保留，防"合法登录清洗计数"，靠窗口自然衰减）
        redisTemplate.delete(userFailKey(dto.getUsername()));
        requireActive(user);
        return issueTokens(user);
    }

    /**
     * 刷新：旧 refresh token 拉黑并轮换签发新对
     */
    public TokenVO refresh(RefreshDTO dto) {
        Claims claims = parseRefresh(dto.getRefreshToken());
        // 原子消费（SETNX）：并发重放只有第一个请求能通过，杜绝同一 refresh token 换出多套新 token
        if (!consumeToken(dto.getRefreshToken(), claims)) {
            throw new BizException(ErrorCode.UNAUTHORIZED.getCode(), "refreshToken 已失效");
        }
        User user = userMapper.selectById(Long.valueOf(claims.getSubject()));
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        requireActive(user);
        return issueTokens(user);
    }

    /**
     * 登出：access token 必拉黑，refresh token 传入则一并拉黑（幂等）
     */
    public void logout(String accessToken, String refreshToken) {
        if (StringUtils.hasText(accessToken)) {
            revokeToken(accessToken);
        }
        if (StringUtils.hasText(refreshToken)) {
            revokeToken(refreshToken);
        }
        log.info("用户登出，Token 已拉黑");
    }

    /* ---------- 内部方法 ---------- */

    private TokenVO issueTokens(User user) {
        String access = JwtUtils.generate(user.getId(), user.getRole(), JwtUtils.TYPE_ACCESS,
                jwtProperties.getAccessTtl(), jwtProperties.getSecret());
        String refresh = JwtUtils.generate(user.getId(), user.getRole(), JwtUtils.TYPE_REFRESH,
                jwtProperties.getRefreshTtl(), jwtProperties.getSecret());
        return new TokenVO(access, refresh);
    }

    private Claims parseRefresh(String token) {
        Claims claims;
        try {
            claims = JwtUtils.parse(token, jwtProperties.getSecret());
        } catch (JwtException | IllegalArgumentException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED.getCode(), "refreshToken 无效或已过期");
        }
        if (!JwtUtils.TYPE_REFRESH.equals(claims.get(JwtUtils.CLAIM_TYPE, String.class))) {
            throw new BizException(ErrorCode.UNAUTHORIZED.getCode(), "仅支持使用 refreshToken 刷新");
        }
        return claims;
    }

    private void requireActive(User user) {
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.FORBIDDEN.getCode(), "账号已被禁用");
        }
    }

    private void revokeToken(String token) {
        try {
            Claims claims = JwtUtils.parse(token, jwtProperties.getSecret());
            long ttlSeconds = Duration.between(Instant.now(), claims.getExpiration().toInstant()).toSeconds();
            if (ttlSeconds <= 0) {
                return; // 已过期，无需拉黑
            }
            redisTemplate.opsForValue().set(blacklistKey(token), claims.getSubject(),
                    Duration.ofSeconds(ttlSeconds));
        } catch (JwtException | IllegalArgumentException e) {
            // 无效/过期 Token 本就不能通过校验，直接忽略
            log.debug("登出时忽略无效 Token：{}", e.getMessage());
        }
    }

    /**
     * 原子消费 Token：SETNX 成功才算首次使用（TTL = Token 剩余有效期），
     * 已被拉黑/已被其他并发请求消费时返回 false
     */
    private boolean consumeToken(String token, Claims claims) {
        Duration ttl = Duration.between(Instant.now(), claims.getExpiration().toInstant());
        if (ttl.isNegative() || ttl.isZero()) {
            return false;
        }
        Boolean firstUse = redisTemplate.opsForValue()
                .setIfAbsent(blacklistKey(token), claims.getSubject(), ttl);
        return Boolean.TRUE.equals(firstUse);
    }

    /* ---------- 登录失败锁定（username + IP 双维度） ---------- */

    private void requireNotLocked(String username, String ip) {
        String userCount = redisTemplate.opsForValue().get(userFailKey(username));
        if (userCount != null && Long.parseLong(userCount) >= LOGIN_MAX_FAILURES) {
            throw new BizException(ErrorCode.RATE_LIMITED.getCode(),
                    "登录失败次数过多，请 " + remainingMinutes(userFailKey(username)) + "后再试");
        }
        String ipCount = redisTemplate.opsForValue().get(ipFailKey(ip));
        if (ipCount != null && Long.parseLong(ipCount) >= IP_MAX_FAILURES) {
            throw new BizException(ErrorCode.RATE_LIMITED.getCode(),
                    "当前网络登录尝试过于频繁，请 " + remainingMinutes(ipFailKey(ip)) + "后再试");
        }
    }

    private void recordLoginFailure(String username, String ip) {
        // username 维度：指数退避——失败越多窗口越长（30s→60s→120s→240s→480s→封顶 15min）
        Long fails = redisTemplate.opsForValue().increment(userFailKey(username));
        if (fails != null) {
            long ttl = Math.min(LOGIN_BACKOFF_BASE_SECONDS << Math.min(fails - 1, 5),
                    LOGIN_LOCK_CAP.getSeconds());
            redisTemplate.expire(userFailKey(username), Duration.ofSeconds(ttl));
        }
        // IP 维度：固定 10 分钟窗口计数（成功登录不清洗）
        Long ipFails = redisTemplate.opsForValue().increment(ipFailKey(ip));
        if (ipFails != null && ipFails == 1L) {
            redisTemplate.expire(ipFailKey(ip), IP_FAILURE_WINDOW);
        }
    }

    /** 锁定 key 剩余有效期的人读文案（"8 分钟"/"54 秒"）；读取失败回退 15 分钟 */
    private String remainingMinutes(String key) {
        try {
            Long ttl = redisTemplate.getExpire(key);
            if (ttl != null && ttl > 0) {
                return ttl >= 60 ? (ttl / 60) + " 分钟" : ttl + " 秒";
            }
        } catch (Exception ignored) {
            // Redis 异常时给保守提示
        }
        return "15 分钟";
    }

    private String userFailKey(String username) {
        return LOGIN_FAIL_USER_PREFIX + username;
    }

    private String ipFailKey(String ip) {
        return LOGIN_FAIL_IP_PREFIX + ip;
    }

    private String blacklistKey(String token) {
        return CommonConstants.AUTH_BLACKLIST_PREFIX + JwtUtils.fingerprint(token);
    }
}
