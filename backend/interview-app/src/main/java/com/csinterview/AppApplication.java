package com.csinterview;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.context.annotation.ComponentScan;

/**
 * 业务单体（8081）：user + question + interview + plan 四域合并。
 *
 * <p>按域分包即模块边界（com.csinterview.user / question / interview / plan），
 * 域间依赖原则：question（基础数据）← interview / plan（上层），避免循环注入。</p>
 *
 * <p>组件扫描显式列出四个业务域（主类不在域包内，避免误扫 common 的自动装配类）。
 * Feign 仅保留对 judge 独立服务的调用；对 user/question 的调用已改为本地注入。</p>
 */
@SpringBootApplication
@ComponentScan(basePackages = {
        "com.csinterview.user",
        "com.csinterview.common.support",
        "com.csinterview.question",
        "com.csinterview.interview",
        "com.csinterview.plan"
})
@ConfigurationPropertiesScan(basePackages = "com.csinterview.user.config")
@EnableFeignClients(basePackages = "com.csinterview.interview.client")
@EnableScheduling
@MapperScan({
        "com.csinterview.user.mapper",
        "com.csinterview.question.mapper",
        "com.csinterview.interview.mapper",
        "com.csinterview.plan.mapper"
})
public class AppApplication {

    public static void main(String[] args) {
        SpringApplication.run(AppApplication.class, args);
    }
}
