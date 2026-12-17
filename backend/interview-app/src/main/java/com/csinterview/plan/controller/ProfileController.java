package com.csinterview.plan.controller;

import com.csinterview.common.pojo.plan.dto.ProfileUpdateDTO;
import com.csinterview.common.pojo.plan.entity.UserProfile;
import com.csinterview.common.result.R;
import com.csinterview.plan.service.ProfileService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户备考画像
 */
@RestController
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;
    private final CurrentUser currentUser;

    /** 获取用户备考画像 */
    @GetMapping
    public R<UserProfile> get() {
        return R.ok(profileService.get(currentUser.userId()));
    }

    /** 更新用户备考画像 */
    @PutMapping
    public R<UserProfile> update(@Valid @RequestBody ProfileUpdateDTO dto) {
        return R.ok(profileService.update(currentUser.userId(), dto));
    }
}
