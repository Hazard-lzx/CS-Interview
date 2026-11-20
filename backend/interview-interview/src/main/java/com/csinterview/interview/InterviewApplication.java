package com.csinterview.interview;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 面试服务（8083，M7）：面试会话/消息持久化、SSE 透传、调用 ai-service、报告存储
 */
@SpringBootApplication
@EnableFeignClients
@EnableScheduling
public class InterviewApplication {

    public static void main(String[] args) {
        SpringApplication.run(InterviewApplication.class, args);
    }
}
