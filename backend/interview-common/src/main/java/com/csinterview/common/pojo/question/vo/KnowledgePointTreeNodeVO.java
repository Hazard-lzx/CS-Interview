package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识点树节点
 */
@Data
public class KnowledgePointTreeNodeVO {

    private Long id;

    private String name;

    private String description;

    private Integer sortOrder;

    private List<KnowledgePointTreeNodeVO> children = new ArrayList<>();
}
