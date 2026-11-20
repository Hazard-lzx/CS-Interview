package com.csinterview.judge.core;

import com.csinterview.common.pojo.question.vo.CodeMetaVO;
import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.judge.gojudge.GoJudgeClient;
import com.csinterview.judge.gojudge.GoJudgeExec;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * 判定引擎（M8）：编译/运行 + 逐用例判定 AC/WA/TLE/MLE/CE/RE。
 *
 * <p>规则（03 文档 §3 + 01 文档 §M8）：</p>
 * <ul>
 *   <li>Java 先编译（失败即 CE，10s/512MB），产物经 fileId 复用，逐用例运行</li>
 *   <li>python3 / javascript 直跑逐用例运行</li>
 *   <li>输出比对：逐行去尾空白 + 忽略文末空行</li>
 *   <li>overall = 首个失败用例的结果；全过 = AC</li>
 *   <li>failedCase：仅 sample 用例下发 input/expected/actual，隐藏用例只给编号</li>
 *   <li>maxTimeMs / maxMemoryKb 取全用例峰值（含编译失败的空集为 0）</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeEngine {

    private final GoJudgeClient goJudge;

    /** 判定结果（judge_task 业务字段 + failedCase 明细） */
    @Data
    public static class Outcome {
        private String result;
        private int passedCases;
        private int totalCases;
        private int maxTimeMs;
        private int maxMemoryKb;
        private String compileError;
        private String runtimeError;
        private Map<String, Object> failedCase;
    }

    /** 单用例判定中间态 */
    private record CaseVerdict(String result, String actual, String runtimeError) {
    }

    public Outcome judge(String language, String code,
                         InternalQuestionCasesVO question, int defaultTimeMs, int defaultMemKb) {
        int timeLimitMs = question.getTimeLimitMs() != null ? question.getTimeLimitMs() : defaultTimeMs;
        int memoryLimitKb = question.getMemoryLimitKb() != null ? question.getMemoryLimitKb() : defaultMemKb;
        Outcome o = new Outcome();
        o.setTotalCases(question.getCases() == null ? 0 : question.getCases().size());

        // LeetCode 风格：该语言有 prelude/driver 元数据时拼接完整源码；缺该语言自动降级完整程序模式
        CodeMetaVO meta = question.getCodeMeta() == null ? null : question.getCodeMeta().get(language);
        boolean lcStyle = meta != null && StringUtils.hasText(meta.getDriverCode());
        String source = lcStyle
                ? meta.getPreludeCode().strip() + "\n" + code.strip() + "\n" + meta.getDriverCode().strip()
                : code;

        // Java：编译一次，产物 fileId 复用逐用例运行（LeetCode 风格 = 多 class 打 zip；完整程序 = 单 Main.class）
        String classFileId = null;
        if ("java".equals(language)) {
            GoJudgeExec compile = lcStyle ? goJudge.compileJavaBundle(source) : goJudge.compileJava(code);
            if (!compile.isSuccess()) {
                o.setResult("CE");
                o.setCompileError(truncate(compile.getStderr()) + leetCodeStyleHint(lcStyle, code));
                return o;
            }
            String artifact = lcStyle ? "app.zip" : "Main.class";
            classFileId = compile.getFileIds() == null ? null : compile.getFileIds().get(artifact);
            if (classFileId == null) {
                o.setResult("CE");
                o.setCompileError(lcStyle ? "编译失败：打包产物缺失" : "编译失败：公共类名必须为 Main");
                return o;
            }
            o.setMaxTimeMs((int) compile.getTimeMs());
            o.setMaxMemoryKb((int) compile.getMemoryKb());
        }

        CaseVerdict firstFail = null;
        InternalQuestionCasesVO.CaseVO firstFailCase = null;
        int firstFailIdx = 0;
        int passed = 0;
        int idx = 0;
        for (InternalQuestionCasesVO.CaseVO c : question.getCases()) {
            idx++;
            GoJudgeExec exec = "java".equals(language)
                    ? (lcStyle
                            ? goJudge.runJavaBundle(classFileId, c.getCaseInput(), timeLimitMs, memoryLimitKb)
                            : goJudge.runJava(classFileId, c.getCaseInput(), timeLimitMs, memoryLimitKb))
                    : goJudge.runSource(language, source, c.getCaseInput(), timeLimitMs, memoryLimitKb);

            o.setMaxTimeMs((int) Math.max(o.getMaxTimeMs(), exec.getTimeMs()));
            o.setMaxMemoryKb((int) Math.max(o.getMaxMemoryKb(), exec.getMemoryKb()));

            CaseVerdict v = verdict(exec, c);
            if (v.result().equals("AC")) {
                passed++;
            } else if (firstFail == null) {
                firstFail = v;
                firstFailCase = c;
                firstFailIdx = idx;
            }
        }
        o.setPassedCases(passed);

        if (firstFail == null) {
            o.setResult("AC");
            return o;
        }
        o.setResult(firstFail.result());
        o.setRuntimeError(firstFail.runtimeError());
        o.setFailedCase(failedCaseOf(firstFailCase, firstFailIdx, firstFail));
        return o;
    }

    /* ---------------- 判定 ---------------- */

    /** 单用例：沙箱状态映射 + 输出比对 */
    private CaseVerdict verdict(GoJudgeExec exec, InternalQuestionCasesVO.CaseVO c) {
        String status = exec.getStatus();
        if (!exec.isSuccess()) {
            return switch (status == null ? "" : status) {
                case "Time Limit Exceeded" -> new CaseVerdict("TLE", null, null);
                case "Memory Limit Exceeded" -> new CaseVerdict("MLE", null, null);
                case "Output Limit Exceeded" -> new CaseVerdict("WA", null, "输出超过上限（32MB）");
                // go-judge 运行期错误状态：非零退出 / 信号 / 显式 Runtime Error
                case "Nonzero Exit Status", "Signalled", "Runtime Error" -> new CaseVerdict("RE",
                        null, truncate(exec.getStderr()));
                default -> new CaseVerdict("SE", null, "沙箱执行异常: " + status);
            };
        }
        // Success：输出比对（逐行去尾空白 + 忽略文末空行）
        if (!normalize(exec.getStdout()).equals(normalize(c.getExpectedOutput()))) {
            return new CaseVerdict("WA", exec.getStdout(), null);
        }
        return new CaseVerdict("AC", null, null);
    }

    /** failedCase：sample 用例可示输入/期望/实际；隐藏用例仅编号（03 文档 §3） */
    private Map<String, Object> failedCaseOf(InternalQuestionCasesVO.CaseVO c, int caseIndex,
                                             CaseVerdict v) {
        Map<String, Object> fc = new HashMap<>();
        fc.put("caseIndex", caseIndex);
        fc.put("isSample", c.getIsSample() != null && c.getIsSample() == 1);
        if (Boolean.TRUE.equals(fc.get("isSample"))) {
            fc.put("input", c.getCaseInput());
            fc.put("expected", c.getExpectedOutput());
            if (v.actual() != null) {
                fc.put("actual", v.actual());
            }
        }
        return fc;
    }

    /** 输出规范化：split 换行 → 每行去尾空白（含 \r）→ 去掉文末空行 */
    static String normalize(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String[] lines = s.split("\n", -1);
        int end = lines.length;
        while (end > 0 && lines[end - 1].strip().isEmpty()) {
            end--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(lines[i].stripTrailing());
        }
        return sb.toString();
    }

    private String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 2000 ? s.substring(0, 2000) + "...(截断)" : s;
    }

    /**
     * LeetCode 风格判题下检测用户误交完整程序（public class Main / main 方法），追加友好提示。
     * 非空返回值以换行开头，直接拼在 compileError 之后。
     */
    private String leetCodeStyleHint(boolean lcStyle, String code) {
        if (!lcStyle) {
            return "";
        }
        if (code != null && (code.contains("public class Main") || code.contains("public static void main"))) {
            return "\n提示：本题为 LeetCode 风格判题，只需提交 class Solution { ... }"
                    + "（不要 public 修饰、Main 类与 stdin 读取代码），系统会自动注入 import 与输入输出处理；"
                    + "报错行号含系统注入的头部代码，仅供参考";
        }
        return "";
    }
}
