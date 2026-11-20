package com.csinterview.common.pojo.judge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 判题提交（03 文档 §3：POST /api/judge/submissions）。
 *
 * <p>刷题模式直接调此接口；面试内提交由 interview 服务代理调用
 * （携带 sessionId，判完经 judge.result 消息回填面试流）。</p>
 */
@Data
public class JudgeSubmitDTO {

    @NotNull
    private Long questionId;

    /** java / python3 / javascript */
    @NotBlank
    @Pattern(regexp = "java|python3|javascript", message = "仅支持 java/python3/javascript")
    @Size(max = 16)
    private String language;

    @NotBlank
    @Size(max = 65535)
    private String code;

    /** 面试内提交时关联（用户直刷不传） */
    private Long sessionId;
}
