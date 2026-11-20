package com.csinterview.common.pojo.interview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 算法环节代码提交（03 文档 §4：POST /{id}/code-submit）。
 *
 * <p>action：submit（默认，判题后回填 ai-service）/ skip（跳过本题，记 0 分）。
 * M8 起提交转 judge 服务异步判题，判完经 judge.result 回填。</p>
 */
@Data
public class CodeSubmitDTO {

    /** submit / skip，缺省 submit */
    private String action;

    /** 算法题 ID（action=submit 必填，M8 真实判题目标题目；skip 可空） */
    private Long questionId;

    /** 候选人代码（action=skip 时可空） */
    @Size(max = 65535)
    private String code;

    /** java / python3 / javascript */
    @NotBlank
    @Size(max = 16)
    private String language;
}
