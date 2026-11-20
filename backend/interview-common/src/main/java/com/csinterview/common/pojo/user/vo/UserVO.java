package com.csinterview.common.pojo.user.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户信息（不含密码）
 */
@Data
public class UserVO {

    private Long id;

    private String username;

    private String nickname;

    private String email;

    private String avatar;

    /** 0学生 1管理员 */
    private Integer role;

    private LocalDateTime createdAt;
}
