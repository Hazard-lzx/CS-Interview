package com.csinterview.common.pojo.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试会话
 */
@Data
@TableName("interview_session")
public class InterviewSession {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** backend/frontend/algorithm/test_ops/common */
    private String positionType;

    /** technical技术面/bagu八股面/project项目面/hr HR面 */
    private String interviewType;

    /** 1简单 2中等 3困难 */
    private Integer difficulty;

    /** 计划提问数 */
    private Integer questionCount;

    /** 扩展配置 JSON 字符串（codingEnabled/followupMax/preselectedQuestions 组卷结果等） */
    private String config;

    /** 关联简历 ID（简历驱动出题时写入，否则 null） */
    private Long resumeId;

    /** LangGraph thread_id，固定 interview-{id}（checkpointer 恢复凭证） */
    private String threadId;

    /** 0待开始 1进行中 2已结束 3中断可恢复 */
    private Integer status;

    /** open/self_intro/bagu/followup/coding/closing */
    private String currentStage;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;

    private LocalDateTime createdAt;
}
