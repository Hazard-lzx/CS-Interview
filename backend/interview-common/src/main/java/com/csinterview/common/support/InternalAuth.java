package com.csinterview.common.support;

import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.result.ErrorCode;
import org.springframework.stereotype.Component;

/**
 * 服务间内部接口鉴权。
 */
@Component
public class InternalAuth {

    private final InternalTokenProperties properties;

    public InternalAuth(InternalTokenProperties properties) {
        this.properties = properties;
    }

    public void requireValid(String token) {
        if (token == null || !properties.getToken().equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }
}
