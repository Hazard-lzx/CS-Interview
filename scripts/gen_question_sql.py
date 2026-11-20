# -*- coding: utf-8 -*-
"""
LeetCode 热题 100 导入脚本：读取 scripts/data/leetcode-hot100/*.json，
生成 scripts/out/03-leetcode-hot100.sql（question + question_test_case + question_kp）。

设计约定：
- question.id = LeetCode 题号（1~1143，稳定且直观）；type=3 算法题；position_type='common'（全岗位通用）
- 算法标签挂载知识点树：backend 树精确匹配「算法与数据结构」叶子；
  algorithm 树按别名映射（贪心与回溯合并、无二叉搜索树/字符串算法叶子则跳过）
- kp_id 由 knowledge-tree JSON 复算（与 gen_knowledge_sql.py 相同的确定性分配），导入前无需查库
- 幂等：按本批题号先删 question_kp / question_test_case / question 再重插

用法：
    python gen_question_sql.py
    mysql --host=127.0.0.1 -uroot -p cs_interview --default-character-set=utf8mb4 < 03-leetcode-hot100.sql
    （PowerShell 用：Get-Content 03-leetcode-hot100.sql | mysql ...）
"""
import json
import sys
from pathlib import Path

from gen_knowledge_sql import ID_BASE, flatten  # 复用知识点 id 的确定性分配逻辑

BASE = Path(__file__).resolve().parent
DATA_DIR = BASE / "data" / "leetcode-hot100"
KT_DIR = BASE / "data" / "knowledge-tree"
OUT_DIR = BASE / "out"

MODULE_NAME = "算法与数据结构"
# algorithm 树的叶子命名与 backend 树不同：别名映射；映射后不存在则跳过该岗位
ALIAS = {
    "algorithm": {
        "二叉搜索树": "二叉树",
        "回溯算法": "贪心与回溯",
        "贪心算法": "贪心与回溯",
        "字符串算法": None,  # algorithm 树无字符串算法叶子
    }
}
VALID_TAGS = {
    "数组与双指针", "滑动窗口", "二分查找", "链表", "栈与队列", "哈希表", "二叉树",
    "二叉搜索树", "堆与优先队列", "图论基础", "回溯算法", "动态规划", "贪心算法",
    "排序算法", "字符串算法",
}
DIFF_NAME = {1: "简单", 2: "中等", 3: "困难"}


def esc(s: str) -> str:
    return (s.replace("\\", "\\\\").replace("'", "''")
             .replace("\r", "\\r").replace("\n", "\\n"))


def leaf_map(position: str) -> dict:
    """重建某岗位「算法与数据结构」模块的 叶子名 -> kp_id 映射（与入库 id 一致）"""
    data = json.loads((KT_DIR / f"{position}.json").read_text(encoding="utf-8"))
    rows = flatten(data["modules"], data["positionType"], ID_BASE[position])
    id2row = {r[0]: r for r in rows}
    children: dict[int, list[int]] = {}
    for r in rows:
        children.setdefault(r[1], []).append(r[0])
    roots = [r[0] for r in rows if r[1] == 0 and r[2] == MODULE_NAME]
    assert len(roots) == 1, f"{position} 树应有且仅有一个「{MODULE_NAME}」模块"
    subtree, stack = [], [roots[0]]
    while stack:
        nid = stack.pop()
        subtree.append(nid)
        stack.extend(children.get(nid, []))
    return {id2row[nid][2]: nid for nid in subtree if not children.get(nid)}


def main():
    files = sorted(DATA_DIR.glob("*.json"))
    problems = []
    for f in files:
        problems.extend(json.loads(f.read_text(encoding="utf-8")))
        print(f"[load] {f.name}")

    ids = [p["lcId"] for p in problems]
    assert len(ids) == 100, f"热题 100 应为 100 题，当前 {len(ids)}"
    assert len(set(ids)) == len(ids), "lcId 重复"

    backend_leaves = leaf_map("backend")
    algorithm_leaves = leaf_map("algorithm")

    q_values, tc_values, kp_values = [], [], []
    kp_seen = set()  # (question_id, kp_id) 去重（uk_q_kp）
    diff_stat = {1: 0, 2: 0, 3: 0}
    tag_usage = {}

    for p in sorted(problems, key=lambda x: x["lcId"]):
        qid, diff = p["lcId"], p["difficulty"]
        assert diff in DIFF_NAME
        assert p["testCases"], f"题 {qid} 无测试用例"
        diff_stat[diff] += 1

        q_values.append(
            f"({qid}, 3, '{esc(p['title'])}', '{esc(p['content'])}', {diff}, "
            f"'common', 'imported', 1)"
        )

        for i, tc in enumerate(p["testCases"], start=1):
            tc_values.append(
                f"({qid}, '{esc(tc['input'])}', '{esc(tc['output'])}', "
                f"{1 if tc['sample'] else 0}, {i})"
            )

        for tag in p["tags"]:
            assert tag in VALID_TAGS, f"题 {qid} 非法标签: {tag}"
            tag_usage[tag] = tag_usage.get(tag, 0) + 1
            for pos, leaves in (("backend", backend_leaves), ("algorithm", algorithm_leaves)):
                name = ALIAS.get(pos, {}).get(tag, tag)
                if name is None or name not in leaves:
                    continue
                key = (qid, leaves[name])
                if key not in kp_seen:
                    kp_seen.add(key)
                    kp_values.append(f"({qid}, {leaves[name]})")

    id_list = ",".join(str(i) for i in sorted(ids))
    lines = [
        "-- LeetCode 热题 100（自动生成，勿手改；源: scripts/data/leetcode-hot100/*.json）",
        "-- 幂等：按本批题号 DELETE 后重插；question.id = LeetCode 题号",
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        f"DELETE FROM `question_kp` WHERE `question_id` IN ({id_list});",
        f"DELETE FROM `question_test_case` WHERE `question_id` IN ({id_list});",
        f"DELETE FROM `question` WHERE `id` IN ({id_list});",
        "INSERT INTO `question` (`id`, `type`, `title`, `content`, `difficulty`, "
        "`position_type`, `source`, `status`) VALUES",
        ",\n".join(q_values) + ";",
        "INSERT INTO `question_test_case` (`question_id`, `case_input`, "
        "`expected_output`, `is_sample`, `sort_order`) VALUES",
        ",\n".join(tc_values) + ";",
        "INSERT INTO `question_kp` (`question_id`, `kp_id`) VALUES",
        ",\n".join(kp_values) + ";",
        "COMMIT;",
    ]

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / "03-leetcode-hot100.sql"
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"\n题目: {len(q_values)}（简单 {diff_stat[1]} / 中等 {diff_stat[2]} / 困难 {diff_stat[3]}）")
    print(f"测试用例: {len(tc_values)}（示例 {sum(1 for v in tc_values if v.split(', ')[3] == '1')}）")
    print(f"知识点关联: {len(kp_values)}")
    print("标签覆盖:", dict(sorted(tag_usage.items(), key=lambda x: -x[1])))
    print(f"\n已生成 {out}")


if __name__ == "__main__":
    sys.exit(main())
