package com.csinterview.common.result;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应体：{ "code": 0, "message": "ok", "data": { } }
 */
@Data
public class R<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private int code;
    private String message;
    private T data;

    public static <T> R<T> ok() {
        return build(ErrorCode.OK.getCode(), ErrorCode.OK.getMessage(), null);
    }

    public static <T> R<T> ok(T data) {
        return build(ErrorCode.OK.getCode(), ErrorCode.OK.getMessage(), data);
    }

    public static <T> R<T> fail(ErrorCode errorCode) {
        return build(errorCode.getCode(), errorCode.getMessage(), null);
    }

    public static <T> R<T> fail(int code, String message) {
        return build(code, message, null);
    }

    @JsonIgnore
    public boolean isOk() {
        return code == ErrorCode.OK.getCode();
    }

    private static <T> R<T> build(int code, String message, T data) {
        R<T> r = new R<>();
        r.setCode(code);
        r.setMessage(message);
        r.setData(data);
        return r;
    }
}
