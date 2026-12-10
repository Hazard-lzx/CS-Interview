package com.csinterview.common.pojo.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试消息流水。meta 为 JSON 字符串（追问深度/token 用量/判题结果），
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

    /** 客户端发言幂等键；AI/系统消息为空。 */
    private String clientRequestId;

    /** 用户消息派发状态：PENDING/DISPATCHING/COMPLETED/FAILED；非用户消息为空。 */
    private String dispatchStatus;

    /** 开始派发时间，用于识别进程重启后遗留的 DISPATCHING 消息。 */
    private LocalDateTime dispatchStartedAt;

    /** JSON 字符串：追问深度/token 用量/判题结果等 */
    private String meta;

    private LocalDateTime createdAt;
}
