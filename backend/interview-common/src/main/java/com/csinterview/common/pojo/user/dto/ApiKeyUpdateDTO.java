package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新 BYOK Key 请求（apiKey 为空则保留原密文）
 */
@Data
public class ApiKeyUpdateDTO {

    @Pattern(regexp = "deepseek|bailian|moonshot|zhipu|openai|siliconflow|custom",
            message = "provider 仅支持 deepseek/bailian/moonshot/zhipu/openai/siliconflow/custom")
    private String provider;

    @Size(max = 64)
    private String label;

    @Size(min = 8, max = 256)
    private String apiKey;

    @Size(max = 256)
    @Pattern(regexp = "^https?://.+", message = "必须是合法的 http(s) 地址")
    private String baseUrl;

    @Size(max = 64)
    private String modelName;

    private Boolean isDefault;
}
