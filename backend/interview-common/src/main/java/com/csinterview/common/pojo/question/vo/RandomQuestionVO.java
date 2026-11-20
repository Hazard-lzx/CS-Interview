package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;

/**
 * 组卷抽题结果（/api/questions/random）。字段形态即 ai-service
 * preselectedQuestions 的条目形态（interview 服务可直接透传）：
 * - 八股题（type=2）：questionId/title/type/kpId/keyPoints（分号分隔，评分锚定）
 * - 算法题（type=3）：额外含 content/sampleCases/timeLimitMs/memoryLimitKb/language
 */
@Data
public class RandomQuestionVO {

    private Long questionId;

    /** 1选择题 2简答(八股) 3算法编程 */
    private Integer type;

    private String title;

    /** 题干详情（算法题的完整题目陈述） */
    private String content;

    private Integer difficulty;

    private String positionType;

    /** 主知识点 ID（取第一个关联知识点） */
    private Long kpId;

    /** 知识点名称列表（八股题作为评分锚点传给 ai-service 的 keyPoints 用分号拼接） */
    private List<String> kpNames;

    /** 算法题限定语言，null 不限 */
    private String language;

    /** 算法题：默认 2000ms */
    private Integer timeLimitMs;

    /** 算法题：默认 256MB */
    private Integer memoryLimitKb;

    /** 算法题示例用例（is_sample=1，隐藏用例不下发） */
    private List<SampleCaseVO> sampleCases;

    @Data
    public static class SampleCaseVO {

        /** stdin 输入 */
        private String input;

        /** 期望 stdout */
        private String expectedOutput;
    }
}
