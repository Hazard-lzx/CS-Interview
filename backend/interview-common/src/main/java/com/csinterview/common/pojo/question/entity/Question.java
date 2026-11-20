package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 题目：1选择题 2简答(八股) 3算法编程
 */
@Data
@TableName("question")
public class Question {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 1选择题 2简答(八股) 3算法编程 */
    private Integer type;

    /** 题干（短，用于列表与检索） */
    private String title;

    /** 题干详情（算法题含输入输出说明/示例） */
    private String content;

    /** 标准答案（选择/简答） */
    private String answer;

    /** 解析 */
    private String analysis;

    /** 1简单 2中等 3困难 */
    private Integer difficulty;

    /** backend/frontend/algorithm/test_ops/common */
    private String positionType;

    /** 算法题限定语言，null 不限 */
    private String language;

    /** 算法题：默认 2000ms */
    private Integer timeLimitMs;

    /** 算法题：默认 256MB */
    private Integer memoryLimitKb;

    /** imported/ai_generated/variant/manual */
    private String source;

    /** 变式题指向母题 */
    private Long originId;

    /** 1上架 0下架 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
