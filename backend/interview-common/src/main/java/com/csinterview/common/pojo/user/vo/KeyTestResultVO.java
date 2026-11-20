package com.csinterview.common.pojo.user.vo;

import lombok.Data;

/**
 * Key 连通性测试结果
 */
@Data
public class KeyTestResultVO {

    private Boolean ok;

    /** 耗时毫秒 */
    private Long latencyMs;

    /** 失败原因（成功为 null） */
    private String error;

    /** 本次测试消耗的 token（成功时有值） */
    private Long tokenIn;

    private Long tokenOut;
}
