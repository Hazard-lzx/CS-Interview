package com.csinterview.common.pojo.plan.event;

import lombok.Data;

/**
 * Topic plan.behavior.event 载荷（question/interview → plan）：
 * 学习行为事件；judge 侧行为事件由 plan 服务消费 judge.result 自行生成。
 *
 * <p>按 userId 做 Kafka 消息 Key 保证同用户有序；一题挂多个知识点时每个知识点发一条。</p>
 */
@Data
public class BehaviorEventMessage {

    /** 生产端生成的幂等键（如 quiz:recordId:kpId / judge:taskId:kpId） */
    private String eventKey;

    /** QUIZ / INTERVIEW / JUDGE */
    private String eventType;

    private Long userId;

    private Long kpId;

    private Long questionId;

    /** 关联面试会话（INTERVIEW 事件用） */
    private Long sessionId;

    /** 归一化 0-100（选择: 100/0，简答: AI 评分，面试: 报告总分） */
    private Double score;

    /** 1 对 / 0 错 */
    private Integer correct;

    public static BehaviorEventMessage quiz(Long userId, Long kpId, Long questionId,
                                            Double score, Integer correct) {
        BehaviorEventMessage m = new BehaviorEventMessage();
        m.setEventType("QUIZ");
        m.setUserId(userId);
        m.setKpId(kpId);
        m.setQuestionId(questionId);
        m.setScore(score);
        m.setCorrect(correct);
        return m;
    }

    /** 面试事件：报告回调后按会话粒度发一条（kpId 为空，仅计入面试统计，不更新知识点掌握度） */
    public static BehaviorEventMessage interview(Long userId, Long sessionId, Double score) {
        BehaviorEventMessage m = new BehaviorEventMessage();
        m.setEventType("INTERVIEW");
        m.setUserId(userId);
        m.setSessionId(sessionId);
        m.setScore(score);
        return m;
    }

    /** JUDGE 事件：AC=100 对，其余=0 错 */
    public static BehaviorEventMessage judge(Long userId, Long kpId, Long questionId,
                                             boolean accepted) {
        BehaviorEventMessage m = new BehaviorEventMessage();
        m.setEventType("JUDGE");
        m.setUserId(userId);
        m.setKpId(kpId);
        m.setQuestionId(questionId);
        m.setScore(accepted ? 100.0 : 0.0);
        m.setCorrect(accepted ? 1 : 0);
        return m;
    }
}
