package com.csinterview.common.pojo.interview.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 报告回调请求（ai-service → interview POST /internal/reports，03 文档 §6.3）。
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

    /** {"basics":..,"depth":..,"coding":..,"expression":..} */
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

    /** status=2 时的失败原因 */
    private String error;
}
