package com.csinterview.user.service;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.UpdateMeDTO;
import com.csinterview.common.pojo.user.entity.User;
import com.csinterview.common.pojo.user.vo.UserVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.stream.Stream;

/**
 * 用户信息查询与更新
 */
@Service
@RequiredArgsConstructor
public class UserInfoService {

    private final UserMapper userMapper;

    /** 查询用户信息*/
    public UserVO me(long userId) {
        return toVo(requireUser(userId));
    }

    /** 更新用户信息*/
       public UserVO updateMe(long userId, UpdateMeDTO dto) {
        requireUser(userId);
        // 全字段为 null 则跳过更新（MyBatis-Plus 非空字段才进 SET）
        boolean allNull = Stream.of(dto.getNickname(), dto.getEmail(), dto.getAvatar())
                .allMatch(Objects::isNull);
        if (!allNull) {
            User patch = new User();
            patch.setId(userId);
            patch.setNickname(dto.getNickname());
            patch.setEmail(dto.getEmail());
            patch.setAvatar(dto.getAvatar());
            userMapper.updateById(patch);
        }
        return me(userId);
    }

    /* ---------- 内部方法 ---------- */

    private User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND.getCode(), "用户不存在");
        }
        return user;
    }

    private UserVO toVo(User user) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setEmail(user.getEmail());
        vo.setAvatar(user.getAvatar());
        vo.setRole(user.getRole());
        vo.setCreatedAt(user.getCreatedAt());
        return vo;
    }
}
