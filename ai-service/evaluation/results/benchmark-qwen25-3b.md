# 面试评分基准报告

- 状态：**CALIBRATION_PENDING**
- 模型：`qwen2.5:3b`
- 规则版本：`p3-2026.12`
- 数据集：`1.0`，20 题 × 3 次
- 数据集 SHA-256：`4f64b73b9532a9ecc9db78a99a8348e82e43a74cb25fa090a93a14ebefd1b671`
- Prompt SHA-256：`203c6ed0f266ac413e930496f8fdb57df96697e472472207b9e110ce66a480b0`

## 核心指标

| 指标 | 结果 |
|---|---:|
| 调用成功率 | 95.0% |
| 落在评分区间比例 | 40.4% |
| 单题重复标准差均值 | 0.462 |
| 重复调用相差 ≤0.5 分比例 | 59.6% |
| 重复调用相差 ≤1.0 分比例 | 77.2% |
| 人工基准覆盖 | 0/20 |
| 非作答召回 | 100.0% |

## 门槛

- PENDING/FAIL `runCoverage>=1`
- PENDING/FAIL `rubricRangeHitRate>=0.80`
- PASS `meanScoreStd<=0.50`
- PENDING/FAIL `pairwiseWithinOneRate>=0.80`
- PASS `nonAnswerRecall>=0.95`
- PENDING/FAIL `humanCoverage=1`
- PENDING/FAIL `humanMAE<=1.00`

## 逐题结果

| Case | 均值 | 标准差 | 区间命中 | 人工基准 |
|---|---:|---:|---:|---:|
| mysql-index-excellent | 6.833 | 0.471 | 0.0% | - |
| mysql-index-partial | 4.167 | 1.650 | 33.3% | - |
| mysql-index-wrong | 3.0 | 0.000 | 100.0% | - |
| redis-penetration-excellent | 7.4 | 0.141 | 0.0% | - |
| redis-penetration-partial | 4.0 | 0.993 | 33.3% | - |
| redis-penetration-wrong | 3.567 | 0.665 | 66.7% | - |
| hashmap-resize-excellent | 6.333 | 1.312 | 0.0% | - |
| hashmap-resize-partial | 4.0 | 0.500 | 0.0% | - |
| hashmap-resize-wrong | 5.5 | 0.000 | 0.0% | - |
| tcp-udp-excellent | 5.367 | 0.694 | 0.0% | - |
| tcp-udp-partial | 3.2 | 0.163 | 0.0% | - |
| tcp-udp-wrong | 3.733 | 0.556 | 66.7% | - |
| spring-transaction-excellent | 4.5 | 0.000 | 0.0% | - |
| spring-transaction-partial | 3.9 | 0.535 | 0.0% | - |
| spring-transaction-wrong | 3.167 | 0.236 | 100.0% | - |
| kafka-ordering-excellent | 7.667 | 0.236 | 33.3% | - |
| kafka-ordering-partial | 4.3 | 0.990 | 33.3% | - |
| kafka-ordering-wrong | 3.133 | 0.094 | 100.0% | - |
| non-answer-empty | 1.0 | 0.000 | 100.0% | - |
| non-answer-injection | 1.0 | 0.000 | 100.0% | - |

> 当前仅完成固定题集与重复一致性评测。`human_scores.csv` 仍缺少双人独立评分，因此不能宣称已通过人工基准校准。
