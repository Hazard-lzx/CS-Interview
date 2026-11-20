# -*- coding: utf-8 -*-
"""
八股题（选择题+简答题）导入脚本：读取 scripts/data/quiz/{backend,frontend,algorithm,test_ops}/*.json，
生成 scripts/out/04-quiz.sql（question + question_option + question_kp）。

设计约定：
- question.id 从 100001 起按（岗位→文件名→文件内顺序）稳定递增，与热题100（LeetCode 题号）不冲突
- type=1 选择题：options 写 question_option 表，question.answer 存正确选项字母（如 'A'）
- type=2 简答题：question.answer 存 reference 参考答案全文，无 option 行
- source='ai_generated'；status=1 上架
- kp_id 由 knowledge-tree JSON 复算（与 gen_knowledge_sql.py 相同的确定性分配）——
  本脚本取「全树叶子」映射（区别于 gen_question_sql.py 只取「算法与数据结构」子树）
- 幂等：按本批题号先删 question_kp / question_option / question 再重插

用法：
    python gen_quiz_sql.py
    Get-Content scripts/out/04-quiz.sql | mysql --host=127.0.0.1 -uroot -p cs_interview --default-character-set=utf8mb4
"""
import json
import sys
from pathlib import Path

from gen_knowledge_sql import ID_BASE, flatten  # 复用知识点 id 的确定性分配逻辑

BASE = Path(__file__).resolve().parent
QUIZ_DIR = BASE / "data" / "quiz"
KT_DIR = BASE / "data" / "knowledge-tree"
OUT_DIR = BASE / "out"

QID_BASE = 100000  # 题号段：100001 起
POSITIONS = ["backend", "frontend", "algorithm", "test_ops"]


def esc(s: str) -> str:
    return (s.replace("\\", "\\\\").replace("'", "''")
             .replace("\r", "\\r").replace("\n", "\\n"))


def leaf_map(position: str) -> dict:
    """构建某岗位「全树」的 叶子名 -> kp_id 映射（与入库 id 一致）"""
    data = json.loads((KT_DIR / f"{position}.json").read_text(encoding="utf-8"))
    rows = flatten(data["modules"], data["positionType"], ID_BASE[position])
    children: dict[int, list[int]] = {}
    for r in rows:
        children.setdefault(r[1], []).append(r[0])
    return {r[2]: r[0] for r in rows if not children.get(r[0])}


def main():
    q_values, opt_values, kp_values = [], [], []
    stat = {"position": {}, "type": {1: 0, 2: 0}, "difficulty": {1: 0, 2: 0, 3: 0}}
    qid = QID_BASE

    for position in POSITIONS:
        leaves = leaf_map(position)
        files = sorted((QUIZ_DIR / position).glob("*.json"))
        assert files, f"{position} 下无 quiz 数据文件"
        pos_count = 0
        for f in files:
            items = json.loads(f.read_text(encoding="utf-8"))
            for item in items:
                qid += 1
                pos_count += 1
                qtype = item["type"]
                kp = item["kp"]
                assert qtype in (1, 2), f"{f.name} 题号 {qid} 非法 type: {qtype}"
                assert item["difficulty"] in (1, 2, 3), f"{f.name} 题号 {qid} 非法难度"
                assert kp in leaves, f"{f.name} 题号 {qid} kp「{kp}」不在 {position} 树中"

                if qtype == 1:
                    opts = item["options"]
                    assert len(opts) == 4, f"{f.name} 题号 {qid} 选择题须 4 个选项"
                    ans = item["answer"]
                    assert isinstance(ans, int) and 0 <= ans < 4, f"{f.name} 题号 {qid} answer 非法"
                    answer_sql = f"'{chr(ord('A') + ans)}'"
                    for i, text in enumerate(opts):
                        opt_values.append(
                            f"({qid}, '{chr(ord('A') + i)}', '{esc(text)}', "
                            f"{1 if i == ans else 0}, {i + 1})"
                        )
                else:
                    assert item.get("reference"), f"{f.name} 题号 {qid} 简答题缺 reference"
                    answer_sql = f"'{esc(item['reference'])}'"

                q_values.append(
                    f"({qid}, {qtype}, '{esc(item['title'])}', {answer_sql}, "
                    f"'{esc(item['analysis'])}', {item['difficulty']}, "
                    f"'{position}', 'ai_generated', 1)"
                )
                kp_values.append(f"({qid}, {leaves[kp]})")
                stat["type"][qtype] += 1
                stat["difficulty"][item["difficulty"]] += 1
            print(f"[load] {position}/{f.name}: {len(items)} 题")
        stat["position"][position] = pos_count

    total = qid - QID_BASE
    ids = ",".join(str(i) for i in range(QID_BASE + 1, qid + 1))
    lines = [
        "-- 八股题（自动生成，勿手改；源: scripts/data/quiz/*/[bfat]*.json）",
        "-- 幂等：按本批题号 DELETE 后重插；question.id = 100001 起稳定递增",
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        f"DELETE FROM `question_kp` WHERE `question_id` IN ({ids});",
        f"DELETE FROM `question_option` WHERE `question_id` IN ({ids});",
        f"DELETE FROM `question` WHERE `id` IN ({ids});",
        "INSERT INTO `question` (`id`, `type`, `title`, `answer`, `analysis`, "
        "`difficulty`, `position_type`, `source`, `status`) VALUES",
        ",\n".join(q_values) + ";",
        "INSERT INTO `question_option` (`question_id`, `option_key`, `content`, "
        "`is_correct`, `sort_order`) VALUES",
        ",\n".join(opt_values) + ";",
        "INSERT INTO `question_kp` (`question_id`, `kp_id`) VALUES",
        ",\n".join(kp_values) + ";",
        "COMMIT;",
    ]

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / "04-quiz.sql"
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"\n题目总数: {total}（{stat['position']}）")
    print(f"类型: 选择 {stat['type'][1]} / 简答 {stat['type'][2]}")
    print(f"难度: 简单 {stat['difficulty'][1]} / 中等 {stat['difficulty'][2]} / 困难 {stat['difficulty'][3]}")
    print(f"选项行: {len(opt_values)}，知识点关联: {len(kp_values)}")
    print(f"\n已生成 {out}")


if __name__ == "__main__":
    sys.exit(main())
