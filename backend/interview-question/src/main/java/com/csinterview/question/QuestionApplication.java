package com.csinterview.question;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 题库服务（8082）：题库管理、知识点树、ES 检索与同步、刷题记录、错题本
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.csinterview.question.mapper")
public class QuestionApplication {

    public static void main(String[] args) {
        SpringApplication.run(QuestionApplication.class, args);
    }
}
