"""Prompt 模板单次替换测试。"""
from app.interview.prompts import render


def test_render_does_not_rescan_placeholder_in_replacement_value():
    result = render("{first} / {second}", first="{second}", second="FINAL")

    assert result == "{second} / FINAL"
