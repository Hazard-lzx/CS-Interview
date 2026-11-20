package com.csinterview.common.exception;

import com.csinterview.common.result.ErrorCode;
import lombok.Getter;

/**
 * 业务异常：携带全局错误码，由 GlobalExceptionHandler 统一转换为 R&lt;T&gt;
 */
@Getter
public class BizException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int code;

    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }
}
