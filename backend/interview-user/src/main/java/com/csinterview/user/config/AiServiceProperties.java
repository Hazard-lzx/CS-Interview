package com.csinterview.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ai-service 连接配置（内网直连，不经网关）
 */
@Data
@ConfigurationProperties(prefix = "ai-service")
public class AiServiceProperties {

    /** 如 http://127.0.0.1:8000 */
    private String baseUrl;

    /** 连通测试读超时（LLM 真实调用，默认 30s） */
    private java.time.Duration readTimeout = java.time.Duration.ofSeconds(30);
}
