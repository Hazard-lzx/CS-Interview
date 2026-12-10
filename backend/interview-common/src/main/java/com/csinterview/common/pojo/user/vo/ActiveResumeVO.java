package com.csinterview.common.pojo.user.vo;

import lombok.Data;

/**
 * 生效简历摘要（进程内契约：ResumeService.activeResume → interview 域组卷加权与项目面注入）
 *
 * <p>content 为 P10 结构化解析结果
 * {"skills":[{name,level}],"projects":[{name,role,stack,highlights}],"education":{}}。
 * 无生效简历时返回 null。合并单体后不再有对应 HTTP 端点。</p>
 */
@Data
public class ActiveResumeVO {

    private Long resumeId;

    private String content;
}
