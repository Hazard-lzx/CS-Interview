package com.csinterview.common.pojo.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 用户备考画像（M9）：目标岗位 / 备考截止 / 自评水平，供周计划生成使用。
 */
@Data
@TableName("user_profile")
public class UserProfile {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** backend/frontend/algorithm/test_ops */
    private String targetPosition;

    private LocalDate examDeadline;

    /** 自评 1-5 */
    private Integer selfLevel;

    private LocalDateTime updatedAt;
}
