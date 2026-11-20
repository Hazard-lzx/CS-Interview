package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 面试统计（场次、平均分、维度雷达历史）
 */
@Data
public class InterviewStatsVO {

    /** 历史总场次 */
    private long totalCount;

    /** 已完成场次（status=2 且报告完成） */
    private long finishedCount;

    /** 进行中/可恢复场次 */
    private long activeCount;

    /** 已完成面试的平均总分（无数据为 null） */
    private Integer avgScore;

    /** 四维平均分 {basics, depth, expression, coding}（无数据为空 Map） */
    private Map<String, Double> dimensionAvg;

    /** 最近雷达历史（按时间倒序，最多 20 条） */
    private List<RadarHistoryItem> history;

    @Data
    public static class RadarHistoryItem {

        private Long sessionId;

        /** 报告生成时间 */
        private String reportedAt;

        private Integer overallScore;

        /** {basics, depth, expression, coding} */
        private Map<String, Double> dimensionScores;
    }
}
