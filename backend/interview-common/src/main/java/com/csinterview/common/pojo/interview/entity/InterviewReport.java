package com.csinterview.common.pojo.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试报告。JSON 字段（dimension_scores/strengths/weaknesses/suggestions/
 * question_reviews/score_breakdown）均以字符串存取，序列化由调用方处理。
 */
@Data
@TableName("interview_report")
public class InterviewReport {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private Long userId;

    /** 总分 0-100 */
    private Integer overallScore;

    /** JSON：实际测到的维度（如未考编程可无 coding） */
    private String dimensionScores;

    /** 总评 */
    private String summary;

    /** JSON 数组：亮点 */
    private String strengths;

    /** JSON 数组：[{"kp":"MySQL索引","desc":"..."}] */
    private String weaknesses;

    /** JSON 数组：改进建议 */
    private String suggestions;

    /** JSON 数组：逐题复盘（可空） */
    private String questionReviews;

    /** JSON：总分计算公式、逐题权重/贡献与质量标记 */
    private String scoreBreakdown;

    /** 0生成中 1完成 2失败 */
    private Integer status;

    /** 报告生成请求最近一次尝试次数 */
    private Integer generationDispatchAttempts;

    /** 下一次允许重投时间；Kafka 不可用时指数退避 */
    private LocalDateTime generationNextAttemptAt;

    /** Kafka 已确认收下生成请求的时间；NULL 表示待投递 */
    private LocalDateTime generationDispatchedAt;

    private LocalDateTime createdAt;
}
