package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 错题本：答错自动收录（AI 弱点标签），复习打卡/再答对流转为已掌握
 */
@Data
@TableName("wrong_book")
public class WrongBook {

    public static final int STATUS_PENDING = 1;
    public static final int STATUS_MASTERED = 0;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long questionId;

    /** 累计答错次数 */
    private Integer wrongCount;

    /** AI 标注，逗号分隔：概念不清/边界遗漏/复杂度超标/语法错误 */
    private String errorTags;

    /** 1待消灭 0已掌握 */
    private Integer status;

    /** 间隔重复字段（二期启用） */
    private LocalDateTime nextReviewAt;

    private LocalDateTime lastWrongAt;

    private LocalDateTime createdAt;
}
