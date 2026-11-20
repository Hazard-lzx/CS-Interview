package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 题目-知识点关联
 */
@Data
@TableName("question_kp")
public class QuestionKp {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long questionId;

    private Long kpId;
}
