package com.csinterview.common.pojo.user.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * GET /api/keys/catalog 响应。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LlmCatalogVO {

    private List<LlmProviderVO> providers = new ArrayList<>();
}
