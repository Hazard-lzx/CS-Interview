package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 算法题测试用例（stdin/stdout 比对）
 */
@Data
@TableName("question_test_case")
public class QuestionTestCase {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long questionId;

    /** stdin 输入 */
    private String caseInput;

    /** 期望 stdout（去尾空白后比对） */
    private String expectedOutput;

    /** 1示例用例（展示给用户） */
    private Integer isSample;

    private Integer sortOrder;
}
