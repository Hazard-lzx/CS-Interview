package com.csinterview.common.pojo.user.vo;

import lombok.Data;

/**
 * 生效简历摘要（GET /internal/resumes/active，03 文档 §1.5）
 *
 * <p>供 interview 组卷加权与项目面注入：content 为 P10 结构化解析结果
 * {"skills":[{name,level}],"projects":[{name,role,stack,highlights}],"education":{}}。
 * 无生效简历时整体为 null。</p>
 */
@Data
public class ActiveResumeVO {

    private Long resumeId;

    private String content;
}
