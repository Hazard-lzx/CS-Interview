package com.csinterview.common.pojo.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理端题目创建/更新（简易版：支持选择题与简答题；算法题走导入脚本）
 */
@Data
public class QuestionAdminDTO {

    /** 1选择题 2简答 */
    @NotNull(message = "题型不能为空")
    private Integer type;

    @NotBlank(message = "题干不能为空")
    @Size(max = 500, message = "题干过长")
    private String title;

    /** 题干详情（算法题说明），选择/简答可空 */
    private String content;

    /** 选择题存正确选项字母（A-D）；简答题存参考答案 */
    @NotBlank(message = "答案不能为空")
    private String answer;

    private String analysis;

    /** 1简单 2中等 3困难 */
    @NotNull(message = "难度不能为空")
    private Integer difficulty;

    @NotBlank(message = "岗位方向不能为空")
    private String positionType;

    /** 1上架 0下架，默认上架 */
    private Integer status;

    /** 关联知识点 id 列表 */
    private List<Long> kpIds;

    /** type=1 时必填 */
    private List<OptionItem> options;

    @Data
    public static class OptionItem {

        /** A/B/C/D */
        @NotBlank(message = "选项标识不能为空")
        private String optionKey;

        @NotBlank(message = "选项内容不能为空")
        private String content;

        /** 1正确 0错误 */
        private Integer isCorrect;
    }
}
