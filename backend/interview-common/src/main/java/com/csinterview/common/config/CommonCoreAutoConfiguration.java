package com.csinterview.common.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * common 模块核心自动装配：无条件的公共配置属性（网关/业务服务均生效）
 */
@AutoConfiguration
@EnableConfigurationProperties(JwtProperties.class)
public class CommonCoreAutoConfiguration {
}
