package com.csinterview.user.service;

import java.util.Map;

/**
 * 各厂商 OpenAI 兼容预置：base url 与默认模型（用户可覆盖）
 */
public final class ProviderPresets {

    private record Preset(String baseUrl, String modelName) {
    }

    private static final Map<String, Preset> PRESETS = Map.of(
            "deepseek", new Preset("https://api.deepseek.com/v1", "deepseek-chat"),
            "bailian", new Preset("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
            "moonshot", new Preset("https://api.moonshot.cn/v1", "moonshot-v1-8k"),
            "zhipu", new Preset("https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"),
            "openai", new Preset("https://api.openai.com/v1", "gpt-4o-mini"),
            "siliconflow", new Preset("https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3")
    );

    private ProviderPresets() {
    }

    public static boolean isCustom(String provider) {
        return "custom".equals(provider);
    }

    public static String defaultBaseUrl(String provider) {
        Preset preset = PRESETS.get(provider);
        return preset != null ? preset.baseUrl() : null;
    }

    public static String defaultModelName(String provider) {
        Preset preset = PRESETS.get(provider);
        return preset != null ? preset.modelName() : null;
    }
}
