package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;

/**
 * 刷题统计：总量概览 + 按日趋势 + 知识点热力
 */
@Data
public class QuizStatsVO {

    /** 有刷题记录的自然天数 */
    private long totalDays;

    private long totalQuestions;

    /** 已判定记录的整体正确率（0-1，无数据为 null） */
    private Double correctRate;

    /** 按日趋势（升序） */
    private List<DailyItem> daily;

    /** 知识点热力（按题量降序 Top 20） */
    private List<KpHeatItem> kpHeat;

    @Data
    public static class DailyItem {
        /** yyyy-MM-dd */
        private String date;
        private long count;
        private long correctCount;
        /** 0-1，该日无判定记录为 null */
        private Double correctRate;
    }

    @Data
    public static class KpHeatItem {
        private Long kpId;
        private String kpName;
        private long count;
        private long correctCount;
        /** 0-1 */
        private Double correctRate;
    }
}
