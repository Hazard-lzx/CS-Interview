# -*- coding: utf-8 -*-
"""
LeetCode 风格判题元数据生成管线（离线脚本，不入 HTTP 服务）。

读取 scripts/data/leetcode-hot100/*.json，为每题 × 每语言（java/python3/javascript）
生成四件套 {prelude, driver, starter, reference}，并用 go-judge 沙箱对全部真实用例
自动验证（reference + prelude/driver 拼接后编译运行，全 AC 才算 ok），产物写入
scripts/data/code-meta/<lcId>.json（断点续跑：已 ok 的跳过，--force 重跑）。

拼接契约（与 backend JudgeEngine 一致）：
    完整源码 = prelude + "\n" + 用户代码 + "\n" + driver

LLM key 来源（二选一）：
  1) 环境变量 GEN_LLM_API_KEY / GEN_LLM_BASE_URL / GEN_LLM_MODEL（优先）
  2) user 服务 BYOK 解析（--user-id，默认 1；需 user 服务在线，复用 app.internal.resolve_key）

用法（在 ai-service 目录下用 .venv 的 python 运行）：
    python scripts/gen_code_meta.py --lc-id 1 --language java   # 单题单语言冒烟
    python scripts/gen_code_meta.py --lc-id 1                   # 单题三语言
    python scripts/gen_code_meta.py                             # 全量（断点续跑）
    python scripts/gen_code_meta.py --force --lc-id 1 --language java
"""
import argparse
import asyncio
import json
import logging
import os
import sys
from pathlib import Path

import httpx
from json_repair import repair_json

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))  # 可导入 app 包

from app.llm import get_chat_model  # noqa: E402

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("gen_code_meta")

REPO_ROOT = Path(__file__).resolve().parents[2]
DATA_DIR = REPO_ROOT / "scripts" / "data" / "leetcode-hot100"
OUT_DIR = REPO_ROOT / "scripts" / "data" / "code-meta"
LANGUAGES = ("java", "python3", "javascript")

# ---------------- 资源限制（对齐 backend GoJudgeClient / 题目默认值） ----------------
RUN_CPU_NS = 2_000_000_000        # 2000ms
RUN_CLOCK_NS = 4_000_000_000      # 墙钟 2 倍
RUN_MEM_BYTES = 268_435_456       # 256MB
COMPILE_CPU_NS = 10_000_000_000   # 编译 10s
COMPILE_MEM_BYTES = 536_870_912   # 编译 512MB
OUTPUT_MAX = 32 * 1024 * 1024
ENV = ["PATH=/usr/bin:/bin", "LANG=en_US.UTF-8", "LC_ALL=en_US.UTF-8"]

# ---------------- Prompt ----------------
SYSTEM_PROMPT = """你是算法题判题包装代码生成器。给定一道算法题（题面含【IO 约定】）与真实测试用例，为指定语言生成四件套，用于把用户提交的 LeetCode 风格核心代码包装成可编译运行的完整程序。

拼接契约（固定，不可违反）：
完整源码 = prelude + "\\n" + 用户代码 + "\\n" + driver

各语言硬约束：
【java】
- prelude：仅 import 语句（至少 java.util.* 与 java.io.*，按需增加），不得有类定义
- driver：按需定义数据结构顶层类（如 ListNode/TreeNode/Node，仅题目需要时才有）；必须含 public class Main，其 main 方法读 stdin、构造入参、调用 new Solution().方法(...)、按【IO 约定】打印 stdout
- starter 与 reference：顶层 class Solution（不带 public 修饰符），公共方法签名一致
- 用户代码不会有 import 和 Main，你的 prelude/driver 必须自包含

【python3】
- prelude：import 语句 + 数据结构类定义（仅题目需要时）+ sys.setrecursionlimit(100000)。注意：Python 类型注解在 def 执行时立即求值，结构类定义必须先于用户代码
- driver：读 stdin、构造入参、调用 Solution().方法(...)、print 输出（顶层直接执行）
- starter 与 reference：class Solution，方法带 self

【javascript】
- prelude：空字符串
- driver：同步读 stdin（require('fs').readFileSync(0, 'utf8')）、构造入参、调用用户的顶层函数、console.log 输出；如需数据结构（链表/树）在 driver 内用 class 定义后构造
- starter 与 reference：顶层 var 方法名 = function(参数) { ... };

通用要求：
- driver 必须逐字对齐题面【IO 约定的输入输出格式（行数、分隔符、特殊值如 null / -1 / true / false）
- reference 必须是能通过全部用例的正确解法，时间复杂度需满足数据范围
- starter 是骨架：完整类/函数 + 与 reference 完全一致的方法签名 + 空实现（return 默认值）
- 输出用 print / System.out.println / console.log，行尾不带多余空白

只输出 JSON（不要围栏、不要解释），四个字段均为代码字符串：
{"prelude": "...", "driver": "...", "starter": "...", "reference": "..."}

示例（twoSum，java）：
prelude:
import java.util.*;
import java.io.*;

driver:
public class Main {
    public static void main(String[] args) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
        int n = Integer.parseInt(br.readLine().trim());
        int[] nums = new int[n];
        StringTokenizer st = new StringTokenizer(br.readLine());
        for (int i = 0; i < n; i++) nums[i] = Integer.parseInt(st.nextToken());
        int target = Integer.parseInt(br.readLine().trim());
        int[] ans = new Solution().twoSum(nums, target);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ans.length; i++) { if (i > 0) sb.append(' '); sb.append(ans[i]); }
        System.out.println(sb);
    }
}

starter:
class Solution {
    public int[] twoSum(int[] nums, int target) {

    }
}

reference:
class Solution {
    public int[] twoSum(int[] nums, int target) {
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < nums.length; i++) {
            int c = target - nums[i];
            if (map.containsKey(c)) return new int[]{map.get(c), i};
            map.put(nums[i], i);
        }
        return new int[0];
    }
}"""


def build_user_prompt(problem: dict, language: str, feedback: str | None = None) -> str:
    samples = problem["testCases"][:3]
    cases_text = "\n\n".join(
        f"用例{i}：\n输入：\n{tc['input']}\n期望输出：\n{tc['output']}"
        for i, tc in enumerate(samples, 1)
    )
    prompt = (
        f"题目：{problem['title']}\n\n"
        f"题面（含【IO 约定】，driver 必须严格按此格式读写）：\n{problem['content']}\n\n"
        f"真实测试用例样例：\n{cases_text}\n\n"
        f"目标语言：{language}\n\n"
        f"请生成 {language} 的四件套 JSON。"
    )
    if feedback:
        prompt += f"\n\n上一次生成验证失败，错误信息如下，请修复后重新输出完整 JSON：\n{feedback}"
    return prompt


# ---------------- LLM ----------------

async def make_key(args) -> dict:
    """key 来源：环境变量优先，其次 user 服务 BYOK 解析"""
    if os.environ.get("GEN_LLM_API_KEY"):
        return {
            "provider": "env",
            "apiKey": os.environ["GEN_LLM_API_KEY"],
            "baseUrl": os.environ.get("GEN_LLM_BASE_URL", "https://api.deepseek.com"),
            "modelName": os.environ.get("GEN_LLM_MODEL", "deepseek-chat"),
        }
    from app.internal import resolve_key, KeyResolveError
    try:
        key = await resolve_key(args.user_id)
        logger.info("BYOK key resolved: provider=%s model=%s", key.get("provider"), key.get("modelName"))
        return key
    except KeyResolveError as e:
        raise SystemExit(f"无可用 LLM key（{e}）。请启动 user 服务或设置 GEN_LLM_API_KEY 环境变量")


def parse_quartet(content: str) -> dict:
    """剥围栏 → 取首尾大括号 → json.loads → json_repair 兜底（同 report_generate 模式）"""
    import re
    text = content.strip()
    if text.startswith("```"):
        text = re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("LLM 输出不含 JSON")
    fragment = text[start:end + 1]
    try:
        data = json.loads(fragment)
    except json.JSONDecodeError:
        data = repair_json(fragment, return_objects=True)
    if not isinstance(data, dict):
        raise ValueError("LLM 输出 JSON 解析失败")
    for field in ("prelude", "driver", "starter", "reference"):
        if not isinstance(data.get(field), str):
            raise ValueError(f"LLM 输出缺少字段 {field}")
    return data


async def generate_once(model, problem: dict, language: str, feedback: str | None) -> dict:
    messages = [
        ("system", SYSTEM_PROMPT),
        ("human", build_user_prompt(problem, language, feedback)),
    ]
    resp = await model.ainvoke(messages)
    return parse_quartet(resp.content)


# ---------------- go-judge 验证 ----------------

class Sandbox:
    """go-judge REST 最小客户端（对齐 backend GoJudgeClient 的参数）"""

    def __init__(self, base_url: str):
        self.base_url = base_url.rstrip("/")

    async def _run(self, cmd: dict) -> dict:
        async with httpx.AsyncClient(timeout=60) as client:
            resp = await client.post(f"{self.base_url}/run", json={"cmd": [cmd]})
            resp.raise_for_status()
            return resp.json()[0]

    async def compile_java(self, source: str) -> tuple[str | None, str | None]:
        """编译 + python3 打 zip；成功返回 (fileId, None)，失败返回 (None, 错误信息)"""
        sh = ("javac -d out Main.java && "
              "python3 -c 'import shutil; shutil.make_archive(\"app\", \"zip\", \"out\")'")
        cmd = {
            "args": ["sh", "-c", sh],
            "env": ENV,
            "files": [{"content": ""}, {"name": "stdout", "max": OUTPUT_MAX},
                      {"name": "stderr", "max": OUTPUT_MAX}],
            "cpuLimit": COMPILE_CPU_NS, "clockLimit": COMPILE_CPU_NS * 2,
            "memoryLimit": COMPILE_MEM_BYTES, "procLimit": 100,
            "copyIn": {"Main.java": {"content": source}},
            "copyOutCached": ["app.zip"],
        }
        r = await self._run(cmd)
        if r.get("status") != "Accepted":
            return None, f"编译失败: {r.get('status')}\n{r.get('files', {}).get('stderr', '')[:1500]}"
        fid = (r.get("fileIds") or {}).get("app.zip")
        if not fid:
            return None, "编译成功但未取到 app.zip 产物"
        return fid, None

    async def run_case(self, language: str, source_or_fid: str, stdin: str) -> tuple[bool, str, str]:
        """单用例运行；返回 (是否成功, stdout, 错误信息)。java 传 fileId，其余传源码。"""
        if language == "java":
            args = ["java", "-Xmx160m", "-Xss64m", "-XX:+UseSerialGC",
                    "-XX:TieredStopAtLevel=1", "-cp", "app.zip", "Main"]
            copy_in = {"app.zip": {"fileId": source_or_fid}}
            proc_limit = 200
        elif language == "python3":
            args, copy_in, proc_limit = ["python3", "main.py"], {"main.py": {"content": source_or_fid}}, 100
        else:
            args, copy_in, proc_limit = ["node", "main.js"], {"main.js": {"content": source_or_fid}}, 100
        cmd = {
            "args": args, "env": ENV,
            "files": [{"content": stdin}, {"name": "stdout", "max": OUTPUT_MAX},
                      {"name": "stderr", "max": OUTPUT_MAX}],
            "cpuLimit": RUN_CPU_NS, "clockLimit": RUN_CLOCK_NS,
            "memoryLimit": RUN_MEM_BYTES, "procLimit": proc_limit,
            "copyIn": copy_in,
        }
        r = await self._run(cmd)
        ok = r.get("status") == "Accepted"
        out = (r.get("files") or {}).get("stdout", "")
        err = "" if ok else f"{r.get('status')}\n{(r.get('files') or {}).get('stderr', '')[:800]}"
        return ok, out, err


def normalize(s: str) -> str:
    """与 backend JudgeEngine.normalize 一致：逐行去尾空白 + 去文末空行"""
    if not s:
        return ""
    lines = s.split("\n")
    end = len(lines)
    while end > 0 and lines[end - 1].strip() == "":
        end -= 1
    return "\n".join(line.rstrip() for line in lines[:end])


async def verify(sandbox: Sandbox, problem: dict, language: str, quartet: dict) -> str | None:
    """reference + prelude/driver 拼接跑全部用例；全 AC 返回 None，否则返回错误描述"""
    full = f"{quartet['prelude'].strip()}\n{quartet['reference'].strip()}\n{quartet['driver'].strip()}"
    fid = None
    if language == "java":
        fid, err = await sandbox.compile_java(full)
        if err:
            return err
    for i, tc in enumerate(problem["testCases"], 1):
        ok, out, err = await sandbox.run_case(language, fid if fid else full, tc["input"])
        if not ok:
            return f"用例{i} 运行失败: {err}"
        if normalize(out) != normalize(tc["output"]):
            return (f"用例{i} 答案错误：\n输入：\n{tc['input']}\n"
                    f"期望输出：\n{tc['output']}\n实际输出：\n{out}")
    return None


# ---------------- 主流程 ----------------

# 同一 lcId 的多语言任务并发写同一 JSON 文件，必须按文件加锁防止 lost update
_file_locks: dict[int, asyncio.Lock] = {}


def _lock_for(lc_id: int) -> asyncio.Lock:
    if lc_id not in _file_locks:
        _file_locks[lc_id] = asyncio.Lock()
    return _file_locks[lc_id]


def load_problems(lc_id: int | None) -> list[dict]:
    problems = []
    for f in sorted(DATA_DIR.glob("*.json")):
        problems.extend(json.loads(f.read_text(encoding="utf-8")))
    if lc_id is not None:
        problems = [p for p in problems if p["lcId"] == lc_id]
        if not problems:
            raise SystemExit(f"未找到 lcId={lc_id} 的题目")
    return problems


def load_out(lc_id: int, slug: str, title: str) -> dict:
    f = OUT_DIR / f"{lc_id}.json"
    if f.exists():
        return json.loads(f.read_text(encoding="utf-8"))
    return {"lcId": lc_id, "slug": slug, "title": title, "metas": {}}


def save_out(data: dict) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    f = OUT_DIR / f"{data['lcId']}.json"
    f.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")


async def gen_one(model, sandbox: Sandbox, problem: dict, language: str,
                  sem: asyncio.Semaphore, force: bool) -> None:
    lc_id, slug = problem["lcId"], problem["slug"]
    lock = _lock_for(lc_id)
    async with lock:
        out = load_out(lc_id, slug, problem["title"])
        existing = out["metas"].get(language)
        if existing and existing.get("status") == "ok" and not force:
            logger.info("[%s/%s] 已 ok，跳过", slug, language)
            return

    async with sem:
        entry = {"status": "failed", "prelude": None, "driver": None,
                 "starter": None, "reference": None, "error": None, "attempts": 0}
        feedback = None
        for attempt in range(1, 4):  # ≤3 次，失败带错误信息重试
            entry["attempts"] = attempt
            try:
                quartet = await generate_once(model, problem, language, feedback)
            except Exception as e:  # noqa: BLE001 - LLM 输出问题进入重试
                feedback = f"生成/解析失败: {e}"
                logger.warning("[%s/%s] 第%d次生成失败: %s", slug, language, attempt, e)
                continue
            entry.update(prelude=quartet["prelude"], driver=quartet["driver"],
                         starter=quartet["starter"], reference=quartet["reference"])
            error = await verify(sandbox, problem, language, quartet)
            if error is None:
                entry["status"] = "ok"
                entry["error"] = None
                logger.info("[%s/%s] 第%d次尝试全用例 AC ✓", slug, language, attempt)
                break
            feedback = error
            entry["error"] = error[:2000]
            logger.warning("[%s/%s] 第%d次验证失败: %s", slug, language, attempt,
                           error.splitlines()[0] if error else "")
        # 保存时重新加载合并，避免并发覆盖同题其他语言的结果
        async with lock:
            out = load_out(lc_id, slug, problem["title"])
            out["metas"][language] = entry
            save_out(out)
        if entry["status"] != "ok":
            logger.error("[%s/%s] 3 次均失败，标记 failed（不产 SQL 行）", slug, language)


async def main() -> None:
    parser = argparse.ArgumentParser(description="生成 LeetCode 风格判题元数据")
    parser.add_argument("--lc-id", type=int, default=None, help="只跑指定题（冒烟用）")
    parser.add_argument("--language", choices=LANGUAGES, default=None, help="只跑指定语言")
    parser.add_argument("--force", action="store_true", help="重跑已 ok 的条目")
    parser.add_argument("--concurrency", type=int, default=4, help="并发数（默认 4）")
    parser.add_argument("--user-id", type=int, default=1, help="BYOK 用户 ID（默认 1）")
    parser.add_argument("--go-judge", default="http://192.168.80.80:5050", help="go-judge 地址")
    args = parser.parse_args()

    problems = load_problems(args.lc_id)
    langs = [args.language] if args.language else list(LANGUAGES)
    key = await make_key(args)
    model = get_chat_model(key, temperature=0.2, max_tokens=8192)
    sandbox = Sandbox(args.go_judge)

    # 健康检查：go-judge 可达性
    try:
        async with httpx.AsyncClient(timeout=8) as client:
            resp = await client.get(f"{args.go_judge}/version")
            resp.raise_for_status()
        logger.info("go-judge 可达: %s", args.go_judge)
    except Exception as e:  # noqa: BLE001
        raise SystemExit(f"go-judge 不可达（{e}），无法自动验证")

    sem = asyncio.Semaphore(args.concurrency)
    tasks = [gen_one(model, sandbox, p, lang, sem, args.force)
             for p in problems for lang in langs]
    await asyncio.gather(*tasks)

    # 统计
    ok = failed = 0
    failed_list = []
    for p in problems:
        out = load_out(p["lcId"], p["slug"], p["title"])
        for lang in langs:
            m = out["metas"].get(lang)
            if m and m.get("status") == "ok":
                ok += 1
            else:
                failed += 1
                failed_list.append(f"{p['slug']}/{lang}")
    logger.info("完成：ok=%d failed=%d", ok, failed)
    if failed_list:
        logger.info("failed 清单：%s", ", ".join(failed_list))


if __name__ == "__main__":
    asyncio.run(main())
