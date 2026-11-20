package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * ai-service 用量回传（内部接口 POST /internal/keys/usage-record 请求体）
 */
@Data
public class UsageRecordDTO {

    @NotNull
    private Long userId;

    /** 为空时记到该用户当前默认 Key（兜底） */
    private Long keyId;

    @NotNull
    @Min(1)
    @Max(1000)
    private Integer callCount;

    @NotNull
    @Min(0)
    private Long tokenIn;

    @NotNull
    @Min(0)
    private Long tokenOut;
}
