# -*- coding: utf-8 -*-
"""
question_code_meta 落库 SQL 生成脚本：读取 scripts/data/code-meta/*.json（仅 status=ok），
生成 scripts/out/05-code-meta.sql（幂等：按题号 DELETE 后重插），并同步拷贝到
docker/mysql/init/05-code-meta.sql 供 MySQL 容器一键初始化。

用法：
    python gen_code_meta_sql.py
    mysql --host=127.0.0.1 -uroot -p cs_interview --default-character-set=utf8mb4 < 05-code-meta.sql
    （PowerShell 用：Get-Content 05-code-meta.sql -Raw | mysql ...，或 mysql -e "source ..."）
"""
import json
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parent
META_DIR = BASE / "data" / "code-meta"
OUT_DIR = BASE / "out"
INIT_DIR = BASE / ".." / "docker" / "mysql" / "init"

LANGS = ("java", "python3", "javascript")


def esc(s: str) -> str:
    """SQL 字符串转义（同 gen_question_sql.py）"""
    return (s.replace("\\", "\\\\").replace("'", "''")
             .replace("\r", "\\r").replace("\n", "\\n"))


def main() -> int:
    files = sorted(META_DIR.glob("*.json"))
    if not files:
        print(f"未找到元数据文件：{META_DIR}")
        return 1

    values = []
    qids = set()
    failed = []
    for f in files:
        data = json.loads(f.read_text(encoding="utf-8"))
        qid = data["lcId"]
        for lang, m in data.get("metas", {}).items():
            if lang not in LANGS:
                continue
            if m.get("status") != "ok":
                failed.append(f"{qid}/{lang}")
                continue
            values.append(
                f"({qid}, '{lang}', '{esc(m['prelude'])}', "
                f"'{esc(m['driver'])}', '{esc(m['starter'])}')"
            )
            qids.add(qid)

    if not values:
        print("无 status=ok 的条目，未生成 SQL")
        return 1

    id_list = ",".join(str(i) for i in sorted(qids))
    lines = [
        "-- LeetCode 风格判题元数据（自动生成，勿手改；源: scripts/data/code-meta/*.json）",
        "-- 幂等：按本批题号 DELETE 后重插；仅含全用例自动验证通过的 (题, 语言)",
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        "CREATE TABLE IF NOT EXISTS `question_code_meta` (",
        "  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,",
        "  `question_id`  BIGINT UNSIGNED NOT NULL COMMENT 'question.id = LeetCode 题号',",
        "  `language`     VARCHAR(16)  NOT NULL COMMENT 'java/python3/javascript',",
        "  `prelude_code` MEDIUMTEXT   NOT NULL COMMENT '文件头拼接块:java=import注入;python3=import+数据结构类定义;javascript=空串',",
        "  `driver_code`  MEDIUMTEXT   NOT NULL COMMENT '文件尾拼接块:读stdin→构造入参→调用户方法→按约定格式打印(java含public class Main)',",
        "  `starter_code` MEDIUMTEXT   NOT NULL COMMENT '前端编辑器默认骨架(LeetCode风格)',",
        "  `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,",
        "  `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,",
        "  PRIMARY KEY (`id`),",
        "  UNIQUE KEY `uk_question_lang` (`question_id`, `language`)",
        ") ENGINE=InnoDB COMMENT='算法题 LeetCode 风格判题元数据(prelude+用户代码+driver)';",
        f"DELETE FROM `question_code_meta` WHERE `question_id` IN ({id_list});",
        "INSERT INTO `question_code_meta` (`question_id`, `language`, `prelude_code`, "
        "`driver_code`, `starter_code`) VALUES",
        ",\n".join(values) + ";",
        "COMMIT;",
    ]

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / "05-code-meta.sql"
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    init = (INIT_DIR / "05-code-meta.sql").resolve()
    init.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"题数: {len(qids)}（{min(qids)}~{max(qids)}），入库行数: {len(values)}")
    by_lang = {lang: sum(1 for v in values if f"'{lang}'" in v) for lang in LANGS}
    print(f"按语言: {by_lang}")
    if failed:
        print(f"跳过 failed 条目 {len(failed)} 个: {', '.join(failed)}")
    print(f"已生成 {out}")
    print(f"已同步 {init}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
