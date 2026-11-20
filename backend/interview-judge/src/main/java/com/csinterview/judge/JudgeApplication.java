package com.csinterview.judge;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 判题服务（8084）：判题调度、go-judge 沙箱调用、结果判定、Kafka 生产消费
 */
@SpringBootApplication
@EnableFeignClients(basePackages = "com.csinterview.judge.feign")
@MapperScan("com.csinterview.judge.mapper")
public class JudgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(JudgeApplication.class, args);
    }
}
