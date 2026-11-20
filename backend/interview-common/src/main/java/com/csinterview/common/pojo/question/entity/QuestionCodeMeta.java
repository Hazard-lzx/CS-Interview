package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 算法题 LeetCode 风格判题元数据（每题每语言一行，uk(question_id, language)）
 */
@Data
@TableName("question_code_meta")
public class QuestionCodeMeta {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long questionId;

    /** java/python3/javascript */
    private String language;

    /** 文件头拼接块 */
    private String preludeCode;

    /** 文件尾拼接块 */
    private String driverCode;

    /** 前端编辑器默认骨架 */
    private String starterCode;
}
