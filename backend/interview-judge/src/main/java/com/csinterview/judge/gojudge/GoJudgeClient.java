package com.csinterview.judge.gojudge;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.result.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * go-judge 沙箱客户端（criyle/executorserver REST 封装，M8）。
 *
 * <p>POST /run 执行单条命令；三语言差异只体现在 args 与 copyIn：
 * java 先 compileJava（copyOutCached 产物 fileId）再 runJava；
 * python3 / javascript 直接 runSource。</p>
 *
 * <p>资源限制（01 文档 §M8）：CPU = 题目时限、墙钟 = 2 倍、内存 = 题目上限；
 * 沙箱默认禁网络/禁多进程（procLimit 收紧）。</p>
 */
@Slf4j
@Component
public class GoJudgeClient {

    private static final long NANO = 1_000_000L;
    private static final int OUTPUT_MAX = 32 * 1024 * 1024;

    private final RestClient restClient;

    public GoJudgeClient(@Value("${gojudge.base-url}") String baseUrl) {
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
    }

    /** Java 编译：产物 Main.class 缓存在沙箱，返回 fileId；失败返回 null（stderr 见返回结果） */
    public GoJudgeExec compileJava(String source) {
        Map<String, Object> cmd = baseCmd(List.of("javac", "Main.java"), 10_000, 512 * 1024, 100);
        // 编译无 stdin
        cmd.put("files", List.of(
                Map.of("content", ""),
                Map.of("name", "stdout", "max", OUTPUT_MAX),
                Map.of("name", "stderr", "max", OUTPUT_MAX)));
        cmd.put("copyIn", Map.of("Main.java", Map.of("content", source)));
        cmd.put("copyOutCached", List.of("Main.class"));
        return postRun(cmd);
    }

    /**
     * LeetCode 风格 Java 编译：拼接源码含多个顶层类（Main/Solution/ListNode 等 + 匿名内部类），
     * 产物打 zip 缓存（app.zip）。注意不能用 jar 工具：其在沙箱 tmpfs 上 Files.move 报 EPERM
     * （2026-11-20 P0 实测），改用沙箱内置 python3 shutil.make_archive 打包，java -cp 同样识别 zip。
     */
    public GoJudgeExec compileJavaBundle(String source) {
        Map<String, Object> cmd = baseCmd(List.of("sh", "-c",
                "javac -d out Main.java && python3 -c 'import shutil; shutil.make_archive(\"app\", \"zip\", \"out\")'"),
                10_000, 512 * 1024, 100);
        cmd.put("files", List.of(
                Map.of("content", ""),
                Map.of("name", "stdout", "max", OUTPUT_MAX),
                Map.of("name", "stderr", "max", OUTPUT_MAX)));
        cmd.put("copyIn", Map.of("Main.java", Map.of("content", source)));
        cmd.put("copyOutCached", List.of("app.zip"));
        return postRun(cmd);
    }

    /** Java 运行：用编译产物 fileId（同沙箱节点缓存命中） */
    public GoJudgeExec runJava(String classFileId, String stdin, int timeLimitMs, int memoryLimitKb) {
        return runJavaWithCp(classFileId, "Main.class", "Main", stdin, timeLimitMs, memoryLimitKb);
    }

    /** LeetCode 风格 Java 运行：zip 产物 fileId 复用，-cp app.zip Main */
    public GoJudgeExec runJavaBundle(String zipFileId, String stdin, int timeLimitMs, int memoryLimitKb) {
        return runJavaWithCp(zipFileId, "app.zip", "Main", stdin, timeLimitMs, memoryLimitKb);
    }

    /** Java 运行通用：classpath 入口名与主类名由调用方决定 */
    private GoJudgeExec runJavaWithCp(String fileId, String cpEntry, String mainClass,
                                      String stdin, int timeLimitMs, int memoryLimitKb) {
        // JVM 总内存受 cgroup 限制，堆给 5/8、栈放宽（深递归）、SerialGC+TieredStopAtLevel=1 提速
        int xmxMb = Math.max(32, (int) (memoryLimitKb / 1024 * 5 / 8));
        Map<String, Object> cmd = baseCmd(
                List.of("java", "-Xmx" + xmxMb + "m", "-Xss64m", "-XX:+UseSerialGC",
                        "-XX:TieredStopAtLevel=1", "-cp", cpEntry, mainClass),
                timeLimitMs, memoryLimitKb, 200);
        cmd.put("files", List.of(
                stdin == null || stdin.isEmpty() ? Map.of("content", "") : Map.of("content", stdin),
                Map.of("name", "stdout", "max", OUTPUT_MAX),
                Map.of("name", "stderr", "max", OUTPUT_MAX)));
        cmd.put("copyIn", Map.of(cpEntry, Map.of("fileId", fileId)));
        return postRun(cmd);
    }

    /** 脚本语言直跑：python3 main.py / node main.js */
    public GoJudgeExec runSource(String language, String source, String stdin,
                                 int timeLimitMs, int memoryLimitKb) {
        String file = "python3".equals(language) ? "main.py" : "main.js";
        String runner = "python3".equals(language) ? "python3" : "node";
        Map<String, Object> cmd = baseCmd(List.of(runner, file), timeLimitMs, memoryLimitKb, 100);
        cmd.put("files", List.of(
                stdin == null || stdin.isEmpty() ? Map.of("content", "") : Map.of("content", stdin),
                Map.of("name", "stdout", "max", OUTPUT_MAX),
                Map.of("name", "stderr", "max", OUTPUT_MAX)));
        cmd.put("copyIn", Map.of(file, Map.of("content", source)));
        return postRun(cmd);
    }

    /* ---------------- 内部 ---------------- */

    private Map<String, Object> baseCmd(List<String> args, int timeLimitMs, int memoryLimitKb, int procLimit) {
        Map<String, Object> cmd = new HashMap<>();
        cmd.put("args", args);
        // PATH 必须显式注入：沙箱不继承宿主环境，缺 PATH 会导致 javac/java/python3/node 找不到
        cmd.put("env", List.of("PATH=/usr/bin:/bin", "LANG=en_US.UTF-8", "LC_ALL=en_US.UTF-8"));
        cmd.put("cpuLimit", timeLimitMs * NANO);
        // 墙钟 2 倍 CPU 时限：sleep 型死循环靠 clockLimit 触发 TLE
        cmd.put("clockLimit", 2L * timeLimitMs * NANO);
        cmd.put("memoryLimit", memoryLimitKb * 1024L);
        cmd.put("procLimit", procLimit);
        return cmd;
    }

    /** POST /run（单条 cmd），沙箱不可达/HTTP 异常 → 50200 业务异常（上层转 SE） */
    private GoJudgeExec postRun(Map<String, Object> cmd) {
        Map<String, Object> body = Map.of("cmd", List.of(cmd));
        try {
            GoJudgeExec[] result = restClient.post()
                    .uri("/run")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GoJudgeExec[].class);
            if (result == null || result.length == 0) {
                throw new BizException(ErrorCode.JUDGE_SANDBOX_ERROR, "沙箱返回空结果");
            }
            return result[0];
        } catch (BizException e) {
            throw e;
        } catch (ResourceAccessException e) {
            log.error("go-judge 沙箱不可达: {}", e.getMessage());
            throw new BizException(ErrorCode.JUDGE_SANDBOX_ERROR, "判题沙箱不可用");
        } catch (Exception e) {
            log.error("go-judge 调用失败: {}", e.getMessage());
            throw new BizException(ErrorCode.JUDGE_SANDBOX_ERROR, "判题沙箱调用失败");
        }
    }
}
