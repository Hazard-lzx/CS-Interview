package com.csinterview.common.exception;

import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 全局异常处理器：仅 Servlet(WebMVC) 应用装配，网关(WebFlux)不生效。
 *
 * <p>HTTP status 与业务码保持一致语义（业务码仍放 body.code，前端双通道兼容）：
 * 40000→400、40100→401、40300→403、40400→404、42900→429、
 * 50000→500、50100→502（上游 LLM 失败）、50200→503（判题沙箱不可用）。
 * 未识别业务码兜底 500——错误绝不能以 HTTP 200 面世，
 * 否则网关重试、监控告警、负载均衡熔断全部失真。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<R<Void>> handleBizException(BizException e) {
        log.warn("业务异常 code={} message={}", e.getCode(), e.getMessage());
        return build(e.getCode(), e.getMessage());
    }

    /**
     * 参数校验失败：取第一条校验错误提示返回
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<R<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(fe -> fe.getField() + " " + fe.getDefaultMessage())
                .orElse(ErrorCode.BAD_REQUEST.getMessage());
        log.warn("参数校验失败 {}", message);
        return build(ErrorCode.BAD_REQUEST.getCode(), message);
    }

    /**
     * 请求体不可读（JSON 缺失/格式非法等）：客户端错误，warn 即可，不打堆栈
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<R<Void>> handleMessageNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return build(ErrorCode.BAD_REQUEST.getCode(), "请求体缺失或 JSON 格式错误");
    }

    /**
     * 缺少必填请求参数
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<R<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少必填参数 {}", e.getParameterName());
        return build(ErrorCode.BAD_REQUEST.getCode(), "缺少必填参数: " + e.getParameterName());
    }

    /**
     * 请求参数类型不匹配（如 ?id=abc 转 Long 失败）
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<R<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不匹配 {}={}", e.getName(), e.getValue());
        return build(ErrorCode.BAD_REQUEST.getCode(), "参数类型错误: " + e.getName());
    }

    /**
     * 请求方法不支持（如对 GET 接口发 POST）
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<R<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持 {}", e.getMessage());
        return build(ErrorCode.BAD_REQUEST.getCode(), "请求方法不支持: " + e.getMethod());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<R<Void>> handleException(Exception e) {
        log.error("未捕获异常", e);
        return build(ErrorCode.INTERNAL_ERROR.getCode(), ErrorCode.INTERNAL_ERROR.getMessage());
    }

    /** 业务码 → HTTP status 映射 + 统一 R 包裹 */
    private ResponseEntity<R<Void>> build(int code, String message) {
        return ResponseEntity.status(httpStatusOf(code)).body(R.fail(code, message));
    }

    private static HttpStatus httpStatusOf(int code) {
        return switch (code) {
            case 40000 -> HttpStatus.BAD_REQUEST;
            case 40100 -> HttpStatus.UNAUTHORIZED;
            case 40300 -> HttpStatus.FORBIDDEN;
            case 40400 -> HttpStatus.NOT_FOUND;
            case 40900 -> HttpStatus.CONFLICT;
            case 42900 -> HttpStatus.TOO_MANY_REQUESTS;
            case 50100 -> HttpStatus.BAD_GATEWAY;
            case 50200 -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}
