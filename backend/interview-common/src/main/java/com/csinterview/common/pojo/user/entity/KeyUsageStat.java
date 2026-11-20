package com.csinterview.common.pojo.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;

/**
 * Key 用量统计（日粒度，token 用量由 ai-service 回传累计）
 */
@Data
@TableName("key_usage_stat")
public class KeyUsageStat {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long keyId;

    private LocalDate statDate;

    private Integer callCount;

    /** 输入 token 累计 */
    private Long tokenIn;

    /** 输出 token 累计 */
    private Long tokenOut;
}
