package com.csinterview.common.pojo.question.vo;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 判题用题数据（judge 服务专用内部契约，M8）。
 *
 * <p>question 服务 GET /internal/questions/{id}/test-cases 返回：
 * 题目限制（时限/内存/限定语言）+ 全量测试用例（含隐藏用例，
 * 仅服务间内网调用，X-Internal-Token 校验，绝不经网关下发前端）。</p>
 */
@Data
public class InternalQuestionCasesVO {

    /** 算法题运行时限（ms），默认 2000 */
    private Integer timeLimitMs;

    /** 内存上限（KB），默认 262144（256MB） */
    private Integer memoryLimitKb;

    /** 限定语言（NULL 不限） */
    private String language;

    /** 测试用例（按 sort_order 升序） */
    private List<CaseVO> cases;

    /** LeetCode 风格判题元数据（key=language）；null 或缺某语言 = 该语言走完整程序模式（降级） */
    private Map<String, CodeMetaVO> codeMeta;

    @Data
    public static class CaseVO {

        private Long id;

        /** stdin 输入 */
        private String caseInput;

        /** 期望 stdout */
        private String expectedOutput;

        /** 1=sample 用例（失败时可向前端展示输入/期望/实际） */
        private Integer isSample;

        private Integer sortOrder;
    }
}
