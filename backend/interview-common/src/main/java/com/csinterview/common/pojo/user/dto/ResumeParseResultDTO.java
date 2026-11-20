package com.csinterview.common.pojo.user.dto;

import lombok.Data;

/**
 * ai-service 解析结果回调（POST /internal/resumes/parse-result）
 *
 * <p>status=1 时 content 必填（P10 结构化 JSON 字符串）；
 * status=2 时 error 必填（失败原因，落 error_msg）。</p>
 */
@Data
public class ResumeParseResultDTO {

    private Long resumeId;

    private Long userId;

    /** 1成功 2失败 */
    private Integer status;

    private String content;

    private String error;
}
