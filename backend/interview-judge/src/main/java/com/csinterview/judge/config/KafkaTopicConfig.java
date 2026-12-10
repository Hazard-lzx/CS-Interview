package com.csinterview.judge.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka Topic 声明（judge.task.submit / judge.result 双 Topic）
 */
@Configuration
public class KafkaTopicConfig {

    public static final String TOPIC_JUDGE_TASK_SUBMIT = "judge.task.submit";
    public static final String TOPIC_JUDGE_RESULT = "judge.result";
    public static final String TOPIC_JUDGE_TASK_SUBMIT_DLQ = TOPIC_JUDGE_TASK_SUBMIT + ".dlq";

    @Bean
    public NewTopic judgeTaskSubmitTopic() {
        return TopicBuilder.name(TOPIC_JUDGE_TASK_SUBMIT).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic judgeResultTopic() {
        return TopicBuilder.name(TOPIC_JUDGE_RESULT).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic judgeTaskSubmitDlqTopic() {
        return TopicBuilder.name(TOPIC_JUDGE_TASK_SUBMIT_DLQ).partitions(3).replicas(1).build();
    }
}
