package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 错题本项
 */
@Data
public class WrongBookVO {

    private Long id;

    private Long questionId;

    private String questionTitle;

    /** 1选择 2简答 3算法 */
    private Integer type;

    private Integer difficulty;

    private Integer wrongCount;

    /** AI 弱点标签（简答题由评分结果标注） */
    private List<String> errorTags;

    /** 1待消灭 0已掌握 */
    private Integer status;

    private LocalDateTime lastWrongAt;

    private LocalDateTime createdAt;
}
