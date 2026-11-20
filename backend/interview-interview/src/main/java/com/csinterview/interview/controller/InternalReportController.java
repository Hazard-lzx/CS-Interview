package com.csinterview.interview.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.interview.dto.InternalReportDTO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.interview.service.InterviewReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务间内部接口（m7-4，不经网关路由，X-Internal-Token 校验）。
 *
 * <p>ai-service 报告生成完成后回调落库（03 文档 §6.3 第一方案：
 * ai.report.generate → P5 生成 → POST /internal/reports UPSERT）。</p>
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalReportController {

    private final InterviewReportService reportService;

    @Value("${internal-token}")
    private String internalToken;

    /** 报告回调：status=1 携带完整报告字段；status=2 仅带 error */
    @PostMapping("/reports")
    public R<Void> saveReport(@RequestBody InternalReportDTO dto,
                              @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        reportService.saveFromAi(dto);
        return R.ok();
    }
}
