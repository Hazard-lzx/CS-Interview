package com.csinterview.common.pojo.question.dto;

import com.csinterview.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 题目检索条件（组合筛选 + 全文检索）
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class QuestionQueryDTO extends PageParam {

    /** 1选择题 2简答 3算法 */
    private Integer type;

    private String positionType;

    /** 1简单 2中等 3困难 */
    private Integer difficulty;

    /** 知识点 id */
    private Long kpId;

    /** 全文检索关键词（题干/内容/知识点名） */
    private String keyword;
}
