package com.csinterview.common.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 全局错误码。
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    OK(0, "ok"),
    BAD_REQUEST(40000, "请求参数错误"),
    UNAUTHORIZED(40100, "未认证或 Token 失效"),
    FORBIDDEN(40300, "无权限"),
    NOT_FOUND(40400, "资源不存在"),
    CONFLICT(40900, "资源状态冲突"),
    RATE_LIMITED(42900, "请求过于频繁，请稍后再试"),
    INTERNAL_ERROR(50000, "服务内部错误"),
    LLM_UPSTREAM_ERROR(50100, "上游 LLM 调用失败"),
    JUDGE_SANDBOX_ERROR(50200, "判题沙箱不可用");

    private final int code;
    private final String message;
}
