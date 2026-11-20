package com.csinterview.question.event;

import lombok.Data;

/**
 * Topic plan.behavior.event 载荷（question/interview/judge → plan）：学习行为事件
 *
 * <p>按 userId 做 Kafka 消息 Key 保证同用户有序；一题挂多个知识点时每个知识点发一条。</p>
 */
@Data
public class BehaviorEventMessage {

    /** QUIZ / INTERVIEW / JUDGE */
    private String eventType;

    private Long userId;

    private Long kpId;

    private Long questionId;

    /** 归一化 0-100（选择: 100/0，简答: AI 评分） */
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
}
