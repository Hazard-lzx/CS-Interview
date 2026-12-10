package com.csinterview.common.pojo.user.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 模型目录（llm-providers.json 根节点，GET /api/keys/catalog 响应）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LlmCatalogVO {

    private int version;
    private String updated;
    private String note;
    private List<LlmProviderVO> providers = new ArrayList<>();
}
