package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 题目公开详情（GET /api/questions/{id}）。
 *
 * <p>刷题作答用：选择题只下发选项不含 isCorrect（判分在服务端，
 * 答案与解析由提交接口回显）；算法题含示例用例，隐藏用例不下发。</p>
 */
@Data
public class QuestionDetailVO {

    private Long id;

    /** 1选择题 2简答 3算法 */
    private Integer type;

    private String title;

    /** 题干详情（算法题含输入输出说明/示例） */
    private String content;

    /** 1简单 2中等 3困难 */
    private Integer difficulty;

    private String positionType;

    /** 算法题限定语言，null 不限 */
    private String language;

    /** 算法题：默认 2000ms */
    private Integer timeLimitMs;

    /** 算法题：默认 256MB */
    private Integer memoryLimitKb;

    private List<String> kpNames;

    /** 知识点 ID，与 kpNames 同序 */
    private List<Long> kpIds;

    /** 仅选择题：不含 isCorrect */
    private List<OptionVO> options;

    /** 仅算法题：is_sample=1 的示例用例 */
    private List<SampleCaseVO> sampleCases;

    /** 仅算法题：LeetCode 风格判题元数据（key=language，前端取 starterCode 作编辑器默认骨架） */
    private Map<String, CodeMetaVO> codeMetas;

    @Data
    public static class OptionVO {

        private String optionKey;

        private String content;
    }

    @Data
    public static class SampleCaseVO {

        private String input;

        private String expectedOutput;
    }
}
