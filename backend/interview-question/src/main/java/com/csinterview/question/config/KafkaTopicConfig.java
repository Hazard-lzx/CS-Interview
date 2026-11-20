package com.csinterview.question.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka Topic 声明（docs/01-总体设计.md §5：统一 3 分区、单副本，KafkaAdmin 启动时自动创建）
 */
@Configuration
public class KafkaTopicConfig {

    public static final String TOPIC_QUIZ_EVALUATE = "ai.quiz.evaluate";
    public static final String TOPIC_QUIZ_RESULT = "ai.quiz.result";
    public static final String TOPIC_BEHAVIOR_EVENT = "plan.behavior.event";

    @Bean
    public NewTopic quizEvaluateTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_EVALUATE).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic quizResultTopic() {
        return TopicBuilder.name(TOPIC_QUIZ_RESULT).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic behaviorEventTopic() {
        return TopicBuilder.name(TOPIC_BEHAVIOR_EVENT).partitions(3).replicas(1).build();
    }
}
