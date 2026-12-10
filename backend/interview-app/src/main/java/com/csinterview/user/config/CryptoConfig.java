package com.csinterview.user.config;

import com.csinterview.user.crypto.AesGcmCrypto;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 加密组件装配
 */
@Configuration
public class CryptoConfig {

    @Bean
    public AesGcmCrypto aesGcmCrypto(ByokProperties properties) {
        return new AesGcmCrypto(properties.getAesKey());
    }
}
