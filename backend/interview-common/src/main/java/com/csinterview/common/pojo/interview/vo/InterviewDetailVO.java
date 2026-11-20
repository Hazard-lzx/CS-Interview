package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话详情（含消息回放，断线重连/历史查看用）
 */
@Data
public class InterviewDetailVO {

    private Long sessionId;

    private String threadId;

    private String positionType;

    private String interviewType;

    private Integer difficulty;

    private Integer questionCount;

    /** 0待开始 1进行中 2已结束 3中断可恢复 */
    private Integer status;

    private String currentStage;

    /** 报告状态：null 无报告 / 0生成中 / 1完成 / 2失败 */
    private Integer reportStatus;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;

    private LocalDateTime createdAt;

    /** 消息回放（按时间正序） */
    private List<MessageVO> messages;

    @Data
    public static class MessageVO {

        private Long messageId;

        /** 0 AI面试官 1 用户 2 系统 */
        private Integer role;

        private String stage;

        private String content;

        /** JSON 字符串（追问深度/token 用量/判题结果），可空 */
        private String meta;

        private LocalDateTime createdAt;
    }
}
