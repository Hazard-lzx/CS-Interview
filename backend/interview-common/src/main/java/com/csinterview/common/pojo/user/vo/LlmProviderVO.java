package com.csinterview.common.pojo.user.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个模型服务商（OpenAI 兼容）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LlmProviderVO {

    private String id;
    private String name;
    private String baseUrl;
    private String docUrl;
    private String keyHint;
    private String keyPrefix;
    private List<LlmModelVO> models = new ArrayList<>();
}
