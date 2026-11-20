package com.csinterview.common.pojo.user.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * BYOK Key 列表项（密钥脱敏）
 */
@Data
public class ApiKeyVO {

    private Long id;

    private String provider;

    private String label;

    /** 脱敏展示，如 sk-1***ab2c */
    private String maskedKey;

    private String baseUrl;

    private String modelName;

    private Boolean isDefault;

    /** 1可用 0失效 */
    private Integer status;

    private LocalDateTime lastTestAt;

    /** 1成功 0失败 */
    private Integer lastTestOk;

    private LocalDateTime createdAt;
}
