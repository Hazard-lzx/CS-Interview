package com.csinterview.common.pojo.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试消息流水（M7）。meta 为 JSON 字符串（追问深度/token 用量/判题结果），
 * 手动序列化存取，不用 TypeHandler。
 */
@Data
@TableName("interview_message")
public class InterviewMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    /** 0 AI面试官 1 用户 2 系统(阶段切换等) */
    private Integer role;

    /** 所属阶段 open/self_intro/bagu/followup/coding/closing */
    private String stage;

    private String content;

    /** JSON 字符串：追问深度/token 用量/判题结果等 */
    private String meta;

    private LocalDateTime createdAt;
}
