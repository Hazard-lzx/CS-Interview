package com.csinterview.question.event;

import lombok.Data;

/**
 * Topic ai.quiz.evaluate 载荷（question → ai-service）：简答评分请求
 *
 * <p>BYOK 四要素不随消息传递（明文 Key 不进 Kafka），ai-service 消费时自行调
 * user 服务 /internal/keys/resolve 获取。</p>
 */
@Data
public class QuizEvaluateRequest {

    /** 即 quiz_record.id，结果回传时的关联键 */
    private Long evaluationId;

    private Long userId;

    private Long questionId;

    private String questionTitle;

    /** 标准要点（question.answer） */
    private String referenceAnswer;

    /** 用户作答 */
    private String userAnswer;

    public static QuizEvaluateRequest of(Long evaluationId, Long userId, Long questionId,
                                         String questionTitle, String referenceAnswer, String userAnswer) {
        QuizEvaluateRequest req = new QuizEvaluateRequest();
        req.setEvaluationId(evaluationId);
        req.setUserId(userId);
        req.setQuestionId(questionId);
        req.setQuestionTitle(questionTitle);
        req.setReferenceAnswer(referenceAnswer);
        req.setUserAnswer(userAnswer);
        return req;
    }
}
