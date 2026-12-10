package com.csinterview.common.pojo.user.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个模型：价格单位为元/百万 token，aliases 为历史模型名兼容列表
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LlmModelVO {

    private String id;
    private String name;
    private Boolean recommended;
    private Double inputPricePerM;
    private Double outputPricePerM;
    private String tag;
    private List<String> aliases = new ArrayList<>();
}
