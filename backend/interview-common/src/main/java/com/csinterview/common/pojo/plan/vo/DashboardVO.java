package com.csinterview.common.pojo.plan.vo;

import lombok.Data;

import java.util.List;

/**
 * GET /api/dashboard 响应（03 文档 §5，M9）
 */
@Data
public class DashboardVO {

    /** 有刷题行为的天数（去重日期） */
    private Long quizDays;

    /** 累计刷题数（去重题目） */
    private Long totalQuestions;

    /** 总正确率 0-1 */
    private Double overallCorrectRate;

    /** 面试场次 */
    private Long interviewCount;

    /** 面试平均分 */
    private Double avgInterviewScore;

    /** 弱项 TopN（掌握度升序） */
    private List<KpPoint> weakPoints;

    /** 强项 TopN（掌握度降序） */
    private List<KpPoint> strongPoints;

    @Data
    public static class KpPoint {

        private Long kpId;

        private String kpName;

        /** 0-1 */
        private Double mastery;

        private Integer sampleCount;
    }
}
