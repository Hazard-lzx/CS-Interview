package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 知识点（树形，parent_id=0 为模块层根节点）
 */
@Data
@TableName("knowledge_point")
public class KnowledgePoint {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 0=根（模块层） */
    private Long parentId;

    /** 如 MySQL索引 / TCP拥塞控制 */
    private String name;

    /** backend/frontend/algorithm/test_ops/common */
    private String positionType;

    private String description;

    private Integer sortOrder;
}
