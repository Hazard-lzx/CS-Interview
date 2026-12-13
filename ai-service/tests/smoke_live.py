"""真实冒烟脚本（DeepSeek）：中断会话续跑 + 完整面试流程

用法：cd ai-service && python tests/smoke_live.py
先决条件：uvicorn 已在 8000 端口运行，Redis 可达。

场景（真实链路验收）：
  会话 interview-9001 曾在 self_intro 阶段因客户端断连中断（stage=open, waiting=none）。
  1) /start 续跑 → 重跑被中断节点，流式自我介绍邀请 → wait_user
  2) 自我介绍 → 暖场评分 → 第一题
  3) 背诵式弱回答 → 期望低分触发追问
  4) 追问回答 → 评分 → 进入算法题 → interrupt
  5) /state 验证 waitingFor=code + interrupt 载荷（断线恢复路径）
  6) /code-result submit(AC) → 点评流 → 收尾邀请
  7) 反问 → 作答 + 结束语 → final
"""
import json
import os
import sys

import httpx

BASE = os.environ.get("AI_SERVICE_BASE_URL", "http://127.0.0.1:8000")
AI_KEY = os.environ.get("DEEPSEEK_API_KEY")
if not AI_KEY:
    raise SystemExit("请先设置 DEEPSEEK_API_KEY 环境变量")
HEADERS = {
    "X-Internal-Token": os.environ.get("INTERNAL_TOKEN", "dev-internal-token-change-me"),
    "X-User-Id": "1",
    "X-AI-Provider": "deepseek",
    "X-AI-Key": AI_KEY,
    "X-AI-Model": os.environ.get("AI_MODEL", "deepseek-v4-flash"),
    "X-AI-Base-Url": "https://api.deepseek.com",
    "X-AI-Key-Id": "1",
}
THREAD = "interview-9001"
START_BODY = {
    "sessionId": 9001,
    "userId": 1,
    "positionType": "backend",
    "interviewType": "technical",
    "difficulty": 2,
    "questionCount": 2,
    "config": {"codingEnabled": True, "followupMax": 2},
    "preselectedQuestions": [
        {"questionId": 31, "title": "讲讲 MySQL 索引", "kpId": 21,
         "keyPoints": "B+树;聚簇索引/二级索引;回表"},
        {"questionId": 101, "title": "两数之和", "type": 3, "kpId": 5,
         "content": "给定数组 nums 和目标值 target, 返回两数下标",
         "sampleCases": [{
             "input": "nums=[2,7,11,15], target=9",
             "expectedOutput": "[0,1]",
         }]},
    ],
}


def stream_post(path: str, body: dict | None) -> dict:
    """消费一条 SSE 流，返回 {events: [...], tokens: str}"""
    events: list[tuple[str, dict]] = []
    with httpx.Client(timeout=120.0) as client:
        with client.stream("POST", BASE + path, headers=HEADERS, json=body) as resp:
            if resp.status_code != 200:
                print(f"  [HTTP {resp.status_code}] {resp.read().decode()[:300]}")
                return {"status": resp.status_code, "events": [], "tokens": ""}
            event, data = None, ""
            for line in resp.iter_lines():
                line = line.rstrip("\r")
                if line.startswith("event: "):
                    event = line[7:]
                elif line.startswith("data: "):
                    data = line[6:]
                elif line == "" and event:
                    events.append((event, json.loads(data)))
                    event, data = None, ""
    tokens = "".join(d.get("content", "") for n, d in events if n == "token")
    return {"status": 200, "events": events, "tokens": tokens}


def show(step: str, result: dict) -> None:
    names = [n for n, _ in result["events"]]
    print(f"\n=== {step} ===")
    print(f"  events: {names}")
    if result["tokens"]:
        print(f"  tokens: {result['tokens'][:150]}{'...' if len(result['tokens']) > 150 else ''}")
    for n, d in result["events"]:
        if n in ("stage", "interrupt", "final", "error"):
            print(f"  [{n}] {d}")


def get_state() -> dict:
    with httpx.Client(timeout=30.0) as client:
        resp = client.get(f"{BASE}/ai/interview/{THREAD}/state", headers=HEADERS)
    return resp.json().get("data", {})


def main() -> int:
    # 1) /start 续跑（会话已存在且卡在节点中间 → re-drive）
    show("1. /start 续跑中断会话", stream_post("/ai/interview/start", START_BODY))
    st = get_state()
    print(f"  state: stage={st.get('stage')} waitingFor={st.get('waitingFor')}")
    assert st.get("waitingFor") == "message", f"续跑后应等待用户发言, 实际: {st}"

    # 2) 自我介绍
    show("2. 自我介绍 → 第一题", stream_post(f"/ai/interview/{THREAD}/message",
          {"content": "我叫张三, 大三, 做过秒杀系统项目, 用 Spring Boot + Redis + MQ。"}))

    # 3) 背诵式弱回答 → 期望追问
    r = stream_post(f"/ai/interview/{THREAD}/message",
          {"content": "索引就是让查询变快, 就是 B+ 树, 反正就是用索引就快。"})
    show("3. 弱回答(背诵式) → 期望追问", r)
    st = get_state()
    print(f"  state: stage={st.get('stage')} followupDepth={st.get('followupDepth')} answered={st.get('answeredCount')}")
    if st.get("followupDepth") == 0:
        print("  [提示] 评分官未触发追问（真实 LLM 判定分数>=7 或无追问缺口），跳过追问步骤")
    else:
        # 4) 追问循环：低分回答可能触发连环追问（followup_max 内），循环答到达标
        round_no = 0
        while st.get("stage") == "followup" and st.get("waitingFor") == "message":
            round_no += 1
            show(f"4.{round_no} 追问回答", stream_post(f"/ai/interview/{THREAD}/message",
                  {"content": "InnoDB 聚簇索引叶子节点存整行数据, 二级索引叶子节点存主键值; "
                              "二级索引查询若取非索引列, 需拿主键回聚簇索引再查一次, 这就是回表; "
                              "覆盖索引(查询列都在索引里)可以避免回表。"}))
            st = get_state()
            print(f"  state: stage={st.get('stage')} followupDepth={st.get('followupDepth')}")
            if round_no >= 3:  # followup_max=2 兜底，防死循环
                break

    # 5) 应进入算法题 interrupt
    st = get_state()
    print(f"\n=== 5. /state 验证算法环节等待 ===")
    print(f"  state: stage={st.get('stage')} waitingFor={st.get('waitingFor')} interrupt={st.get('interrupt')}")
    assert st.get("waitingFor") == "code", f"应等待判题, 实际: {st}"
    assert (st.get("interrupt") or {}).get("reason") == "coding"

    # 6) 判题回填（AC）
    show("6. /code-result submit(AC) → 代码点评", stream_post(f"/ai/interview/{THREAD}/code-result",
          {"action": "submit", "judgeResult": {
              "result": "AC", "passedCases": 10, "totalCases": 10,
              "timeMs": 38, "memoryKb": 18432, "language": "java",
              "code": "class Solution { public int[] twoSum(int[] nums, int target) { java.util.Map<Integer,Integer> m = new java.util.HashMap<>(); for (int i=0;i<nums.length;i++){ Integer j=m.get(target-nums[i]); if(j!=null) return new int[]{j,i}; m.put(nums[i],i);} return new int[]{}; } }",
          }}))
    st = get_state()
    print(f"  state: waitingFor={st.get('waitingFor')} answered={st.get('answeredCount')}")
    assert st.get("waitingFor") == "closing_question"

    # 7) 反问 → 结束
    show("7. 反问 → 作答+结束语 → final", stream_post(f"/ai/interview/{THREAD}/message",
          {"content": "你们团队用什么技术栈?"}))
    st = get_state()
    print(f"  state: finished={st.get('finished')} waitingFor={st.get('waitingFor')}")
    assert st.get("finished") is True

    print("\n冒烟全部通过 ✔")
    return 0


if __name__ == "__main__":
    sys.exit(main())
