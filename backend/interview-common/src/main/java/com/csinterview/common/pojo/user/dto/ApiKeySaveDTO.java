package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增 BYOK Key 请求
 */
@Data
public class ApiKeySaveDTO {

    @NotBlank
    @Pattern(regexp = "deepseek|bailian|moonshot|zhipu|openai|siliconflow|custom",
            message = "provider 仅支持 deepseek/bailian/moonshot/zhipu/openai/siliconflow/custom")
    private String provider;

    @Size(max = 64)
    private String label;

    @NotBlank
    @Size(min = 8, max = 256)
    private String apiKey;

    /** OpenAI 兼容 base url，空则用 provider 预置；custom 必填 */
    @Size(max = 256)
    @Pattern(regexp = "^https?://.+", message = "必须是合法的 http(s) 地址")
    private String baseUrl;

    /** 空则用 provider 预置默认模型 */
    @Size(max = 64)
    private String modelName;

    private Boolean isDefault;
}
