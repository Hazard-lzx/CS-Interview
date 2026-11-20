package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

/**
 * 创建面试会话响应（03 文档 §4.1）
 */
@Data
public class InterviewCreateVO {

    private Long sessionId;

    /** LangGraph thread_id，固定 interview-{sessionId} */
    private String threadId;

    /** 会话生命周期：CREATED（已创建待进入）/ FINISHED（已结束） */
    private String status;
}
