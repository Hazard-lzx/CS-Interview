package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.plan.dto.ProfileUpdateDTO;
import com.csinterview.common.pojo.plan.entity.UserProfile;
import com.csinterview.plan.mapper.UserProfileMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 用户备考画像（M9）：目标岗位 / 备考截止 / 自评水平，周计划生成时读取。
 */
@Service
@RequiredArgsConstructor
public class ProfileService {

    private final UserProfileMapper profileMapper;

    public UserProfile get(long userId) {
        return profileMapper.selectOne(new LambdaQueryWrapper<UserProfile>()
                .eq(UserProfile::getUserId, userId));
    }

    /** UPSERT（uk_user） */
    public UserProfile update(long userId, ProfileUpdateDTO dto) {
        UserProfile profile = get(userId);
        boolean exists = profile != null;
        if (!exists) {
            profile = new UserProfile();
            profile.setUserId(userId);
        }
        profile.setTargetPosition(dto.getTargetPosition());
        profile.setExamDeadline(dto.getExamDeadline());
        profile.setSelfLevel(dto.getSelfLevel() == null ? 2 : dto.getSelfLevel());
        if (exists) {
            profileMapper.updateById(profile);
        } else {
            profileMapper.insert(profile);
        }
        return profile;
    }
}
