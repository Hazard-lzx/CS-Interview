package com.csinterview.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BYOK 密钥加密配置。
 */
@Data
@ConfigurationProperties(prefix = "byok")
public class ByokProperties {

    /** AES-256-GCM 密钥，由 BYOK_AES_KEY 注入。 */
    private String aesKey;
}
