package com.csinterview.user.controller;

import com.csinterview.common.pojo.user.dto.UpdateMeDTO;
import com.csinterview.common.pojo.user.vo.UserVO;
import com.csinterview.common.result.R;
import com.csinterview.user.service.UserInfoService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户信息接口
 */
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserInfoService userInfoService;
    private final CurrentUser currentUser;

    /** 获取当前登录用户信息（由网关透传的用户身份中解析 userId） */
    @GetMapping("/me")
    public R<UserVO> me() {
        return R.ok(userInfoService.me(currentUser.userId()));
    }
    /** 更新当前登录用户信息，返回更新后的用户信息 */
    @PutMapping("/me")
    public R<UserVO> updateMe(@Valid @RequestBody UpdateMeDTO dto) {
        return R.ok(userInfoService.updateMe(currentUser.userId(), dto));
    }
}
