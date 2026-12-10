package com.csinterview.common.pojo.judge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 判题任务（judge_task 表）
 */
@Data
@TableName("judge_task")
public class JudgeTask {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_JUDGING = 1;
    public static final int STATUS_FINISHED = 2;
    public static final int STATUS_FAILED = 3;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 对外展示编号 */
    private String submissionNo;

    private Long userId;

    private Long questionId;

    /** 面试内提交时关联会话 */
    private Long sessionId;

    /** java / python3 / javascript */
    private String language;

    private String code;

    /** 0排队 1判题中 2完成 3失败(SE) */
    private Integer status;

    /** AC/WA/TLE/MLE/CE/SE */
    private String result;

    private Integer passedCases;

    private Integer totalCases;

    private Integer maxTimeMs;

    private Integer maxMemoryKb;

    /** 编译错误信息 */
    private String compileError;

    /** 运行错误(stderr节选) */
    private String runtimeError;

    /** 失败用例明细 JSON；Kafka 投递失败后重放时复用 */
    private String failedCase;

    private LocalDateTime createdAt;

    private LocalDateTime finishedAt;
}
