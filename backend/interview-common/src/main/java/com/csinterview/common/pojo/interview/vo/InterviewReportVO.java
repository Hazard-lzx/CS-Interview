package com.csinterview.common.pojo.interview.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 面试报告查询结果（GET /{id}/report）。
 * status：0生成中（前端轮询）/ 1完成 / 2失败。
 */
@Data
public class InterviewReportVO {

    private Long sessionId;

    private Integer status;

    private Integer overallScore;

    /** 实际测到的维度；未测维度可缺失，例如无编程题时没有 coding */
    private Map<String, Integer> dimensionScores;

    private String summary;

    private List<String> strengths;

    private List<Map<String, String>> weaknesses;

    private List<String> suggestions;

    private List<Map<String, Object>> questionReviews;

    /** 总分计算依据；旧报告可能为空 */
    private Map<String, Object> scoreBreakdown;

    private LocalDateTime createdAt;
}
