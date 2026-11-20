package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 选择题选项
 */
@Data
@TableName("question_option")
public class QuestionOption {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long questionId;

    /** A/B/C/D */
    private String optionKey;

    private String content;

    /** 1正确 0错误 */
    private Integer isCorrect;

    private Integer sortOrder;
}
