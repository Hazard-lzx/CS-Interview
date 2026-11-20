package com.csinterview.common.pojo.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户简历（M11）：OSS 对象 + P10 结构化解析结果
 */
@Data
@TableName("resume")
public class Resume {

    /** 解析状态：0待解析 1完成 2失败 */
    public static final int PARSE_PENDING = 0;
    public static final int PARSE_DONE = 1;
    public static final int PARSE_FAILED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String fileName;

    /** OSS 对象地址 */
    private String ossUrl;

    /** 文件 MD5（重复上传去重） */
    private String fileHash;

    /** 0待解析 1完成 2失败 */
    private Integer parseStatus;

    /** P10 结构化结果 {"skills":[{name,level}],"projects":[{name,role,stack,highlights}],"education":{}} */
    private String parsedContent;

    /** 1当前生效简历 */
    private Integer isActive;

    private String errorMsg;

    private LocalDateTime createdAt;
}
