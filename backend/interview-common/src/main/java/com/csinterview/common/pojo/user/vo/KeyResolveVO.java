package com.csinterview.common.pojo.user.vo;

import lombok.Data;

/**
 * 解析用户默认 Key（内部 Feign 契约，供 interview 服务组装 X-AI-* Header）
 */
@Data
public class KeyResolveVO {

    /** Key 主键（供 ai-service 用量回传定位 key_usage_stat 行） */
    private Long keyId;

    private String provider;

    /** 解密后的明文 Key（仅内网传递，日志须脱敏） */
    private String apiKey;

    private String baseUrl;

    private String modelName;
}
