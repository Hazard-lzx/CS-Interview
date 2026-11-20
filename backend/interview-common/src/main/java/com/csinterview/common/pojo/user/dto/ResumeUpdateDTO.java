package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 修正简历解析结果（03 文档 §1.4 PUT /api/resumes/{id}）
 *
 * <p>content 为 P10 结构化 JSON 字符串：{"skills":[{name,level}],"projects":[...],"education":{}}。
 * 修正后生效于组卷（技能加权与项目面注入）。</p>
 */
@Data
public class ResumeUpdateDTO {

    @NotBlank(message = "解析结果内容不能为空")
    private String content;
}
