package com.csinterview.gateway.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 限流配置（docs/01-总体设计.md §8：AI 接口 10 次/分钟/用户，普通接口 60 次/分钟）
 */
@Data
@ConfigurationProperties(prefix = "gateway.rate-limit")
public class RateLimitProperties {

    /** 总开关（压测/联调时可关闭） */
    private boolean enabled = true;

    /** AI 相关接口（连通测试/面试）每窗口配额 */
    private int ai = 10;

    /** 普通接口每窗口配额 */
    private int normal = 60;

    /** 窗口长度（秒） */
    private int windowSeconds = 60;
}
