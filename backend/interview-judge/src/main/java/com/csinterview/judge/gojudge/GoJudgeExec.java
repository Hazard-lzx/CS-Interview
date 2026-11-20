package com.csinterview.judge.gojudge;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.Map;

/**
 * go-judge /run 单条执行结果（executorserver 响应模型）。
 *
 * <p>原始字段 time/runTime 单位 ns、memory 单位 bytes，
 * getTimeMs()/getMemoryKb() 为向上取整换算值。</p>
 *
 * <p>注意 go-judge v1.13.x 实际响应：</p>
 * <ul>
 *   <li>成功状态字符串为 "Accepted"（非 "Success"）</li>
 *   <li>命名文件（name=stdout/stderr）的内容回显在 files map 中，
 *       顶层无 stdout/stderr 字段，故通过 getStdout()/getStderr() 代理</li>
 * </ul>
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class GoJudgeExec {

    /** Accepted / Nonzero Exit Status / Signalled / Time Limit Exceeded / Memory Limit Exceeded / Output Limit Exceeded / File Error / Internal Error */
    private String status;

    private Integer exitCode;

    /** CPU 耗时（ns，原始） */
    @JsonProperty("time")
    private long timeNs;

    /** 峰值内存（bytes，原始） */
    @JsonProperty("memory")
    private long memoryBytes;

    /** 命名文件回显（stdout/stderr 内容实际在此） */
    private Map<String, String> files;

    /** copyOutCached 产物（编译后 Main.class 的 fileId） */
    private Map<String, String> fileIds;

    /** CPU 耗时（ms，向上取整，至少 1） */
    public long getTimeMs() {
        return Math.max(1, (timeNs + 999_999) / 1_000_000);
    }

    /** 峰值内存（KB，向上取整） */
    public long getMemoryKb() {
        return (memoryBytes + 1023) / 1024;
    }

    public String getStdout() {
        return files == null ? null : files.get("stdout");
    }

    public String getStderr() {
        return files == null ? null : files.get("stderr");
    }

    public boolean isSuccess() {
        return "Accepted".equals(status);
    }
}
