package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;

/**
 * 题目列表项
 */
@Data
public class QuestionListVO {

    private Long id;

    /** 1选择题 2简答 3算法 */
    private Integer type;

    private String title;

    /** 1简单 2中等 3困难 */
    private Integer difficulty;

    private String positionType;

    /** 1上架 0下架 */
    private Integer status;

    private List<String> kpNames;

    /** 知识点 ID，与 kpNames 同序 */
    private List<Long> kpIds;
}
