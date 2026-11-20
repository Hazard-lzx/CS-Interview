package com.csinterview.common.pojo.interview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户发言请求（03 文档 §4.3）
 */
@Data
public class MessageSendDTO {

    @NotBlank
    @Size(max = 4000)
    private String content;
}
