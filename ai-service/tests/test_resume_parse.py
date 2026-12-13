"""简历解析输出上限与字段收敛测试。"""
import json

from app.resume_parse import MAX_ITEMS, parse_resume


def test_parse_resume_caps_skills_at_configured_limit():
    content = json.dumps({
        "skills": [
            {"name": f"技能{i}", "level": "熟悉"}
            for i in range(MAX_ITEMS["skills"] + 20)
        ],
        "projects": [],
        "education": {},
    }, ensure_ascii=False)

    result = parse_resume(content)

    assert len(result["skills"]) == MAX_ITEMS["skills"]
    assert result["skills"][0]["name"] == "技能0"
    assert result["skills"][-1]["name"] == f"技能{MAX_ITEMS['skills'] - 1}"


def test_parse_resume_allows_empty_skills_when_project_exists():
    result = parse_resume(json.dumps({
        "skills": [],
        "projects": [{"name": "面试系统", "role": "后端"}],
        "education": {},
    }, ensure_ascii=False))

    assert result["skills"] == []
    assert result["projects"][0]["name"] == "面试系统"
