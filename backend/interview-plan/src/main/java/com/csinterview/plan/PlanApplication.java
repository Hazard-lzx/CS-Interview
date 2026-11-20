package com.csinterview.plan;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 规划服务（M9）：行为事件消费 → 掌握度模型（EMA + 时间衰减）→
 * 画像聚合/仪表盘 → LLM 周计划生成（P8，失败降级规则模板）→ 计划管理 + 打卡。
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients(basePackages = "com.csinterview.plan.feign")
@MapperScan("com.csinterview.plan.mapper")
public class PlanApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlanApplication.class, args);
    }
}
