package com.csinterview.common.pojo.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户自有 LLM Key（BYOK），密钥以 AES-GCM 密文存储
 */
@Data
@TableName("user_api_key")
public class UserApiKey {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** deepseek/bailian/moonshot/zhipu/openai/siliconflow/custom */
    private String provider;

    /** 用户自定义备注名 */
    private String label;

    /** AES-GCM 密文（nonce + ciphertext + tag） */
    private byte[] apiKeyCipher;

    /** OpenAI 兼容 base url */
    private String baseUrl;

    /** 如 deepseek-chat / qwen-plus */
    private String modelName;

    /** 1默认 Key（同用户唯一） */
    private Integer isDefault;

    /** 1可用 0失效（连通性测试失败） */
    private Integer status;

    private LocalDateTime lastTestAt;

    /** 1成功 0失败 */
    private Integer lastTestOk;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
