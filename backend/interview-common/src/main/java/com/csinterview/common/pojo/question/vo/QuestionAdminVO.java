package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端题目详情（含选项与知识点）
 */
@Data
public class QuestionAdminVO {

    private Long id;

    private Integer type;

    private String title;

    private String content;

    private String answer;

    private String analysis;

    private Integer difficulty;

    private String positionType;

    private Integer status;

    private String source;

    private List<OptionVO> options;

    private List<KpVO> kps;

    private LocalDateTime updatedAt;

    @Data
    public static class OptionVO {

        private String optionKey;

        private String content;

        private Integer isCorrect;
    }

    @Data
    public static class KpVO {

        private Long id;

        private String name;
    }
}
