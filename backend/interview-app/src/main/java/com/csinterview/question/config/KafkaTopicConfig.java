package com.csinterview.question.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka Topic 声明（统一3分区、单副本，KafkaAdmin 启动时自动创建）
 */
@Configuration
public class KafkaTopicConfig {

    public static final String TOPIC_QUIZ_EVALUATE = "ai.quiz.evaluate";
    public static final String TOPIC_QUIZ_RESULT = "ai.quiz.result";
    public static final String TOPIC_BEHAVIOR_EVENT = "plan.behavior.event";
    public static final String TOPIC_JUDGE_RESULT = "judge.result";
    public static final String TOPIC_RESUME_PARSE = "ai.resume.parse";
    public static final String TOPIC_REPORT_GENERATE = "ai.report.generate";
    public static final String TOPIC_QUIZ_RESULT_DLQ = TOPIC_QUIZ_RESULT + ".dlq";
    public static final String TOPIC_BEHAVIOR_EVENT_DLQ = TOPIC_BEHAVIOR_EVENT + ".dlq";
    public static final String TOPIC_JUDGE_RESULT_DLQ = TOPIC_JUDGE_RESULT + ".dlq";
    public static final String TOPIC_QUIZ_EVALUATE_DLQ = TOPIC_QUIZ_EVALUATE + ".dlq";
    public static final String TOPIC_RESUME_PARSE_DLQ = TOPIC_RESUME_PARSE + ".dlq";
    public static final String TOPIC_REPORT_GENERATE_DLQ = TOPIC_REPORT_GENERATE + ".dlq";

    /** 刷题评价事件 */
    @Bean
    public NewTopic quizEvaluateTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_EVALUATE).partitions(3).replicas(1).build();
    }

    /** 刷题结果事件 */
    @Bean
    public NewTopic quizResultTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_RESULT).partitions(3).replicas(1).build();
    }

    /** 行为事件 */
    @Bean
    public NewTopic behaviorEventTopic() {
        return TopicBuilder.name(TOPIC_BEHAVIOR_EVENT).partitions(3).replicas(1).build();
    }

    /** 刷题结果事件 DLQ */
    @Bean
    public NewTopic quizResultDlqTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_RESULT_DLQ).partitions(3).replicas(1).build();
    }

    /** 行为事件 DLQ */
    @Bean
    public NewTopic behaviorEventDlqTopic() {
        return TopicBuilder.name(TOPIC_BEHAVIOR_EVENT_DLQ).partitions(3).replicas(1).build();
    }

    /** 判题结果事件 */
    @Bean
    public NewTopic judgeResultTopic() {
        return TopicBuilder.name(TOPIC_JUDGE_RESULT).partitions(3).replicas(1).build();
    }

    /** 判题结果事件 DLQ */
    @Bean
    public NewTopic judgeResultDlqTopic() {
        return TopicBuilder.name(TOPIC_JUDGE_RESULT_DLQ).partitions(3).replicas(1).build();
    }

    /** 简历解析事件 */
    @Bean
    public NewTopic resumeParseTopic() {
        return TopicBuilder.name(TOPIC_RESUME_PARSE).partitions(3).replicas(1).build();
    }

    /** 生成报告事件 */
    @Bean
    public NewTopic reportGenerateTopic() {
        return TopicBuilder.name(TOPIC_REPORT_GENERATE).partitions(3).replicas(1).build();
    }

    /** 刷题评价事件 DLQ */
    @Bean
    public NewTopic quizEvaluateDlqTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_EVALUATE_DLQ).partitions(3).replicas(1).build();
    }

    /** 简历解析事件 DLQ */
    @Bean
    public NewTopic resumeParseDlqTopic() {
        return TopicBuilder.name(TOPIC_RESUME_PARSE_DLQ).partitions(3).replicas(1).build();
    }

    /** 生成报告事件 DLQ */
    @Bean
    public NewTopic reportGenerateDlqTopic() {
        return TopicBuilder.name(TOPIC_REPORT_GENERATE_DLQ).partitions(3).replicas(1).build();
    }
}
