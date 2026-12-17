package com.csinterview.user.support;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.result.ErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 从网关透传的 X-User-Id 头解析当前登录用户
 */
@Component
public class CurrentUser {

    /** 获取当前登录用户 ID */
    public long userId() {
        Long userId = optionalUserId();
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    /** 获取当前登录用户 ID（可选） */
    public Long optionalUserId() {
        var attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return null;
        }
        String value = attrs.getRequest().getHeader(CommonConstants.HEADER_USER_ID);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
    }
}
