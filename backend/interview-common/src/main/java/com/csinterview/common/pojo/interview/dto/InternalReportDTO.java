package com.csinterview.common.pojo.interview.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 报告回调请求（ai-service → interview POST /internal/reports）。
 *
 * <p>status=1 携带完整报告字段；status=2 仅携带 error（生成失败落库，前端可提示重试）。
 * List/Map 字段由 Jackson 反序列化，落库时手动序列化为 JSON 字符串。</p>
 */
@Data
public class InternalReportDTO {

    private Long sessionId;

    private Long userId;

    /** 1完成 2失败 */
    private Integer status;

    /** 总分 0-100 */
    private Integer overallScore;

    /** 实际测到的维度；未测维度可缺失，例如无编程题时没有 coding */
    private Map<String, Integer> dimensionScores;

    private String summary;

    /** 亮点 */
    private List<String> strengths;

    /** [{"kp":"MySQL索引","desc":"..."}] */
    private List<Map<String, String>> weaknesses;

    /** 改进建议 */
    private List<String> suggestions;

    /** 逐题复盘 [{"title","score","oneLineComment"}] */
    private List<Map<String, Object>> questionReviews;

    /** 总分计算依据（逐题权重、维度分、质量标记） */
    private Map<String, Object> scoreBreakdown;

    /** status=2 时的失败原因 */
    private String error;
}
