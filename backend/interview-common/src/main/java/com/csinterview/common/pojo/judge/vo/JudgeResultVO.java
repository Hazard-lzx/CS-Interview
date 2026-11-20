package com.csinterview.common.pojo.judge.vo;

import lombok.Data;

import java.util.Map;

/**
 * 判题结果（03 文档 §3：GET /api/judge/submissions/{submissionNo} 响应；
 * judge.result Kafka 消息同构，M8）。
 *
 * <p>failedCase：隐藏用例不下发输入/期望/实际，仅返回第 N 个用例失败
 * （map 内键：input/expected/actual/isSample/caseIndex，隐藏用例仅
 * isSample=false + caseIndex）。</p>
 */
@Data
public class JudgeResultVO {

    private String submissionNo;

    /** PENDING / JUDGING / FINISHED / FAILED */
    private String status;

    /** AC/WA/TLE/MLE/CE/SE（status=FINISHED/FAILED 时有值） */
    private String result;

    private Integer passedCases;

    private Integer totalCases;

    private Integer maxTimeMs;

    private Integer maxMemoryKb;

    private String compileError;

    private String runtimeError;

    /** {caseIndex, isSample, input?, expected?, actual?}，仅首个失败用例 */
    private Map<String, Object> failedCase;
}
