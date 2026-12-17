package com.csinterview.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 可供用户选择的模型平台配置，仅在应用启动时加载。
 */
@Data
@ConfigurationProperties(prefix = "byok.catalog")
public class LlmCatalogProperties {

    private List<Provider> providers = new ArrayList<>();

    @Data
    public static class Provider {
        private String id;
        private String name;
        private String baseUrl;
    }
}
