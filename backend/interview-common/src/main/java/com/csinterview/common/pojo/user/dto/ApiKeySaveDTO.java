package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增 BYOK Key 请求。
 */
@Data
public class ApiKeySaveDTO {

    /** 平台 ID，必须是服务端平台目录中的一项 */
    @NotBlank
    @Size(max = 32)
    private String provider;

    @Size(max = 64)
    private String label;

    @NotBlank
    @Size(min = 8, max = 256)
    private String apiKey;

    /** 模型名由用户直接提供，不依赖服务端模型清单 */
    @NotBlank
    @Size(max = 64)
    private String modelName;

    private Boolean isDefault;
}
