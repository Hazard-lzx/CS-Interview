# AI 评分质量评测

这组评测回答三个问题：

1. **模型是否打对分？** 固定 `golden_set.json` 中 20 道题覆盖优秀、合格、背诵式、概念错误、空答和提示词注入；每题有明确的 0-10 预期分数区间。
2. **同一答案重复评分是否稳定？** 以相同 Prompt、相同规则版本、温度 0 连续调用 N 次，统计单题标准差、极差以及相差不超过 0.5/1.0 分的比例。
3. **模型是否接近人工判断？** `human_scores.csv` 要求两名独立评审分别打分；分歧较大时填写仲裁分。只有双人数据完整后，报告才输出 `PASS/FAIL`。

## 运行

```powershell
cd ai-service
python evaluation/run_benchmark.py --validate-only

$env:EVAL_API_KEY="..."
$env:EVAL_BASE_URL="https://api.deepseek.com"
$env:EVAL_MODEL="deepseek-chat"
python evaluation/run_benchmark.py --repeats 3 --concurrency 2
```

结果写入 `evaluation/results/benchmark-*.json` 和同名 Markdown。报告记录模型、数据集哈希、Prompt 哈希、规则版本和代码提交号，不记录 API Key。

## 人工评分协议

- 评审 A、B 独立完成，不互相查看分数。
- 按 `golden_set.json` 的标准要点和 `app/interview/prompts.py` 中的 P3 评分锚点评分。
- 分数保留 0.5 分粒度；错误类型标在 notes 中。
- 两人相差超过 1.5 分时，由第三人或项目负责人填写 `adjudicated_score`。
- 人工数据全部填写前，状态保持 `CALIBRATION_PENDING`，不能把规则对齐结果包装成人工验收结果。

## 当前通过门槛

- 调用成功率：100%
- 落在预期区间：≥ 80%
- 单题重复标准差均值：≤ 0.50
- 重复调用相差 ≤ 1 分的比例：≥ 80%
- 非作答召回：≥ 95%
- 人工基准覆盖：100%
- 模型均分与人工基准的 MAE：≤ 1.0

## 与线上报告的关系

线上评分仍走真实 BYOK 和模型结构化输出。面试报告的总分、四维分和逐题分由 `app/scoring_audit.py` 使用逐题评分确定性复算，因此报告中的总分可以直接展示公式、每题权重和贡献度。该基准用于验证逐题评分官的质量，不替代线上路由、护栏和全图测试。
