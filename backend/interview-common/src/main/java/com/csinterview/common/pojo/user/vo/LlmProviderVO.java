package com.csinterview.common.pojo.user.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 用户可选择的一个模型平台。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LlmProviderVO {

    private String id;
    private String name;
    private String baseUrl;
}
