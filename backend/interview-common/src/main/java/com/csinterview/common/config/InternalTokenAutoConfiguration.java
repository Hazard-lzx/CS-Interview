package com.csinterview.common.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 有内部接口的服务启用共享 Token 配置；网关不读取该 Bean。
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "internal", name = "token")
@EnableConfigurationProperties(InternalTokenProperties.class)
public class InternalTokenAutoConfiguration {
}
