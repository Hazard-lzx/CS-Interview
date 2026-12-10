package com.csinterview.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BYOK 密钥加密配置
 */
@Data
@ConfigurationProperties(prefix = "byok")
public class ByokProperties {

    /** AES-256-GCM 密钥（hex 编码，32 字节 = 64 个 hex 字符），生产经 BYOK_AES_KEY 注入 */
    private String aesKey;

    /**
     * 外部模型目录路径（可选）。配置后按文件修改时间热加载；
     * 留空或文件不存在时回退 classpath:llm-providers.json。
     */
    private String catalogPath;
}
