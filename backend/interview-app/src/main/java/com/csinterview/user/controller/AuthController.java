package com.csinterview.user.controller;

import com.csinterview.common.pojo.user.dto.LoginDTO;
import com.csinterview.common.pojo.user.dto.LogoutDTO;
import com.csinterview.common.pojo.user.dto.RefreshDTO;
import com.csinterview.common.pojo.user.dto.RegisterDTO;
import com.csinterview.common.pojo.user.vo.TokenVO;
import com.csinterview.common.result.R;
import com.csinterview.user.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口（网关白名单，无需 access token）
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /** 注册，data 为新用户 ID */
    @PostMapping("/register")
    public R<Long> register(@Valid @RequestBody RegisterDTO dto) {
        return R.ok(authService.register(dto));
    }

    @PostMapping("/login")
    public R<TokenVO> login(@Valid @RequestBody LoginDTO dto) {
        return R.ok(authService.login(dto));
    }

    /** 刷新双 Token（旧 refresh 拉黑轮换） */
    @PostMapping("/refresh")
    public R<TokenVO> refresh(@Valid @RequestBody RefreshDTO dto) {
        return R.ok(authService.refresh(dto));
    }

    /** 登出：access/refresh Token 进 Redis 黑名单（幂等） */
    @PostMapping("/logout")
    public R<Void> logout(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                          @RequestBody(required = false) LogoutDTO dto) {
        String accessToken = null;
        if (authorization != null && authorization.startsWith("Bearer ")) {
            accessToken = authorization.substring("Bearer ".length());
        }
        authService.logout(accessToken, dto == null ? null : dto.getRefreshToken());
        return R.ok();
    }
}
