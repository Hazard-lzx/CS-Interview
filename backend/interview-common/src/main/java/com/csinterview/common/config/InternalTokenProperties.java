package com.csinterview.common.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 服务间内部接口共享密钥配置。
 */
@Data
@Validated
@ConfigurationProperties(prefix = "internal")
public class InternalTokenProperties {

    /** 与 Java 服务、ai-service 的 X-Internal-Token 保持一致 */
    @NotBlank
    private String token;
}
