# -*- coding: utf-8 -*-
"""
知识点树导入脚本：读取 scripts/data/knowledge-tree/*.json，生成幂等 SQL。
用法：
    python gen_knowledge_sql.py                # 全部岗位
    python gen_knowledge_sql.py backend        # 仅指定岗位
生成 scripts/out/02-knowledge-tree.sql，随后用 mysql 客户端导入：
    mysql --host=127.0.0.1 -uroot -p cs_interview --default-character-set=utf8mb4 < 02-knowledge-tree.sql
幂等策略：按岗位 DELETE 后重插（id 由 idBase 段内顺序分配，重复导入 id 稳定）。
"""
import json
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parent
DATA_DIR = BASE / "data" / "knowledge-tree"
OUT_DIR = BASE / "out"

# 岗位 id 段（backend: 1000+，frontend: 2000+，algorithm: 3000+，test_ops: 4000+）
ID_BASE = {"backend": 1000, "frontend": 2000, "algorithm": 3000, "test_ops": 4000}


def esc(s: str) -> str:
    return s.replace("\\", "\\\\").replace("'", "''")


def flatten(modules, position_type, id_base):
    """递归展开树，返回行列表 (id, parent_id, name, description, sort_order)"""
    rows = []
    counter = [id_base]

    def walk(node, parent_id, sort_order):
        counter[0] += 1
        node_id = counter[0]
        rows.append((node_id, parent_id, node["name"],
                     node.get("description", ""), sort_order))
        children = node.get("children", [])
        for i, child in enumerate(children, start=1):
            if isinstance(child, str):
                counter[0] += 1
                rows.append((counter[0], node_id, child, "", i))
            else:
                walk(child, node_id, i)
        return node_id

    for i, mod in enumerate(modules, start=1):
        walk(mod, 0, i)
    return rows


def gen(position):
    path = DATA_DIR / f"{position}.json"
    data = json.loads(path.read_text(encoding="utf-8"))
    position_type = data["positionType"]
    assert position_type == position, f"{path} 内 positionType 与文件名不一致"
    rows = flatten(data["modules"], position_type, ID_BASE[position])

    lines = [
        "-- 知识点树（自动生成，勿手改；源: scripts/data/knowledge-tree/%s.json）" % position,
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        f"DELETE FROM `knowledge_point` WHERE `position_type` = '{position_type}';",
        "INSERT INTO `knowledge_point` (`id`, `parent_id`, `name`, `position_type`, `description`, `sort_order`) VALUES",
    ]
    values = ",\n".join(
        f"({r[0]}, {r[1]}, '{esc(r[2])}', '{position_type}', '{esc(r[3])}', {r[4]})"
        for r in rows
    )
    lines.append(values + ";")
    lines.append("COMMIT;")
    print(f"[{position}] {len(rows)} 行（含模块节点）")
    return "\n".join(lines)


def main():
    positions = sys.argv[1:] or list(ID_BASE.keys())
    for p in positions:
        if p not in ID_BASE:
            print(f"未知岗位: {p}，可选: {list(ID_BASE.keys())}")
            sys.exit(1)

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / "02-knowledge-tree.sql"
    body = "\n\n".join(gen(p) for p in positions)
    out.write_text(body + "\n", encoding="utf-8")
    print(f"已生成 {out}")


if __name__ == "__main__":
    main()
