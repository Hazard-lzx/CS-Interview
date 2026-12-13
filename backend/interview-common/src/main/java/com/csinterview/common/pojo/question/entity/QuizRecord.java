package com.csinterview.common.pojo.question.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 刷题记录（question 服务内用于删除题目时的引用检查，判分字段见 ai/judge 服务）
 */
@Data
@TableName("quiz_record")
public class QuizRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long questionId;

    private String answerContent;

    private Long judgeTaskId;

    private Integer isCorrect;

    private Integer score;

    private String aiFeedback;

    private Integer durationMs;

    private String clientRequestId;

    private LocalDateTime createdAt;
}
