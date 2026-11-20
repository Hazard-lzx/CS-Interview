package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 面试报告查询结果（03 文档 §4：GET /{id}/report）。
 * status：0生成中（前端轮询）/ 1完成 / 2失败。
 */
@Data
public class InterviewReportVO {

    private Long sessionId;

    private Integer status;

    private Integer overallScore;

    /** {"basics":..,"depth":..,"coding":..,"expression":..} */
    private Map<String, Integer> dimensionScores;

    private String summary;

    private List<String> strengths;

    private List<Map<String, String>> weaknesses;

    private List<String> suggestions;

    private List<Map<String, Object>> questionReviews;

    private LocalDateTime createdAt;
}
