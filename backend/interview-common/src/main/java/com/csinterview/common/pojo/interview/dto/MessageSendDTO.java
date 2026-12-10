package com.csinterview.common.pojo.interview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户发言请求
 */
@Data
public class MessageSendDTO {

    /** 客户端一次性请求 ID；断线重试必须复用，服务端据此保证消息幂等。 */
    @NotBlank
    @Size(max = 64)
    private String requestId;

    @NotBlank
    @Size(max = 4000)
    private String content;
}
