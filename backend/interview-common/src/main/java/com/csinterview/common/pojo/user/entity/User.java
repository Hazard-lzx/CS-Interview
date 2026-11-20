package com.csinterview.common.pojo.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户表（表名 user 为 MySQL 保留字，须反引号转义）
 */
@Data
@TableName("`user`")
public class User {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户名，登录凭证 */
    private String username;

    /** BCrypt 密文 */
    private String passwordHash;

    /** 昵称 */
    private String nickname;

    private String email;

    private String avatar;

    /** 0学生 1管理员 */
    private Integer role;

    /** 1正常 0禁用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
