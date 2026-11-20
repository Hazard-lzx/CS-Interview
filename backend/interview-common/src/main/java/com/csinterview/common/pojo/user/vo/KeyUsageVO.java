package com.csinterview.common.pojo.user.vo;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * Key 用量统计（日粒度 + 按 Key 汇总）
 */
@Data
public class KeyUsageVO {

    /** 按日汇总（跨 Key） */
    private List<DailyUsage> daily;

    /** 按 Key 汇总（全周期） */
    private List<KeySummary> byKey;

    @Data
    public static class DailyUsage {

        private LocalDate statDate;

        private Integer callCount;

        private Long tokenIn;

        private Long tokenOut;
    }

    @Data
    public static class KeySummary {

        private Long keyId;

        private String provider;

        private String label;

        private Integer callCount;

        private Long tokenIn;

        private Long tokenOut;
    }
}
