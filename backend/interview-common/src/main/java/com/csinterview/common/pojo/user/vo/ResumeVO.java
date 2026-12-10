package com.csinterview.common.pojo.user.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 简历列表/详情 VO
 */
@Data
public class ResumeVO {

    private Long resumeId;

    private String fileName;

    /** 原始文件 OSS 地址（供预览/下载） */
    private String fileUrl;

    /** 0待解析 1完成 2失败 */
    private Integer parseStatus;

    /** 1当前生效简历 */
    private Integer isActive;

    private String errorMsg;

    /** 详情返回结构化解析结果（列表不返回） */
    private String parsedContent;

    private LocalDateTime createdAt;
}
