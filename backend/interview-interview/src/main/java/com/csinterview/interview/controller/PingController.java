package com.csinterview.interview.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.result.R;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * M1 链路验收探针：验证网关转发与 X-User-Id / X-Trace-Id 透传
 */
@RestController
@RequestMapping("/api/interviews")
public class PingController {

    @GetMapping("/ping")
    public R<Map<String, String>> ping(
            @RequestHeader(value = CommonConstants.HEADER_USER_ID, required = false) String userId,
            @RequestHeader(value = CommonConstants.HEADER_TRACE_ID, required = false) String traceId) {
        Map<String, String> echo = new HashMap<>();
        echo.put("service", "interview-interview");
        echo.put("userId", userId);
        echo.put("traceId", traceId);
        return R.ok(echo);
    }
}
