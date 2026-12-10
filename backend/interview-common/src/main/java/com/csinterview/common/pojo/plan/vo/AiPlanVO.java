package com.csinterview.common.pojo.plan.vo;

import lombok.Data;

import java.util.List;

/**
 * ai-service POST /ai/plan/generate 响应 data
 */
@Data
public class AiPlanVO {

    private String title;

    private List<Item> items;

    @Data
    public static class Item {

        private Integer weekNo;

        private Integer dayNo;

        private String content;

        private List<Long> kpIds;

        /** quiz / interview / review */
        private String resourceType;
    }
}
