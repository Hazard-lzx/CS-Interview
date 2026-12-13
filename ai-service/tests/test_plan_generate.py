"""计划生成输出中的知识点白名单校验。"""
import json

from app.plan_generate import parse_plan


def _plan_content(kp_ids: list[int]) -> str:
    return json.dumps({
        "title": "四周后端计划",
        "items": [{
            "weekNo": 1,
            "dayNo": 1,
            "content": "复习 MySQL 索引",
            "kpIds": kp_ids,
            "resourceType": "quiz",
        }],
    }, ensure_ascii=False)


def test_parse_plan_rejects_all_kp_ids_when_whitelist_is_empty():
    result = parse_plan(_plan_content([21, 999]), weeks=4, valid_kp_ids=set())

    assert result["items"][0]["kpIds"] == []


def test_parse_plan_keeps_only_whitelisted_kp_ids():
    result = parse_plan(_plan_content([21, 999, 21]), weeks=4, valid_kp_ids={21})

    assert result["items"][0]["kpIds"] == [21]
