package com.csinterview.interview.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * ai-service 连接配置（内网直连，不经网关，X-Internal-Token 鉴权）
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "ai-service")
public class AiServiceProperties {

    /** 如 http://127.0.0.1:8000 */
    private String baseUrl = "http://127.0.0.1:8000";

    /** 非流式接口（/state）读超时 */
    private Duration readTimeout = Duration.ofSeconds(30);
}
