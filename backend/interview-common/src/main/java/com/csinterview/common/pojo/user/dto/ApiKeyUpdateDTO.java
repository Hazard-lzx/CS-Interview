package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新 BYOK Key 请求；apiKey 和 modelName 为空时保持原值。
 */
@Data
public class ApiKeyUpdateDTO {

    @Size(max = 32)
    private String provider;

    @Size(max = 64)
    private String label;

    @Size(min = 8, max = 256)
    private String apiKey;

    /** 模型名由用户直接提供，不依赖服务端模型清单 */
    @Size(max = 64)
    private String modelName;

    private Boolean isDefault;
}
