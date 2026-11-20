package com.csinterview.user;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 用户服务（8081）：注册登录、用户信息、BYOK Key 管理（AES-GCM）、简历
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.csinterview.user.mapper")
public class UserApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserApplication.class, args);
    }
}
