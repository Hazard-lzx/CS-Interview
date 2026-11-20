package com.csinterview.user.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.ResumeParseResultDTO;
import com.csinterview.common.pojo.user.dto.UsageRecordDTO;
import com.csinterview.common.pojo.user.vo.ActiveResumeVO;
import com.csinterview.common.pojo.user.vo.KeyResolveVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.user.service.ApiKeyService;
import com.csinterview.user.service.KeyUsageService;
import com.csinterview.user.service.ResumeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务间内部接口（不经网关路由，X-Internal-Token 校验）
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalController {

    private final ApiKeyService apiKeyService;
    private final KeyUsageService keyUsageService;
    private final ResumeService resumeService;

    @Value("${internal-token}")
    private String internalToken;

    /**
     * 解析用户默认 Key（供 interview 服务组装 X-AI-* Header）
     *
     * @param usage 使用场景（如 AI_INTERVIEW），当前统一取默认 Key，预留扩展
     */
    @GetMapping("/keys/resolve")
    public R<KeyResolveVO> resolveKey(@RequestParam Long userId,
                                      @RequestParam String usage,
                                      @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        return R.ok(apiKeyService.resolveDefault(userId));
    }

    /**
     * ai-service 用量回传：token 用量日粒度累计到 key_usage_stat
     */
    @PostMapping("/keys/usage-record")
    public R<Void> recordUsage(@Valid @RequestBody UsageRecordDTO dto,
                               @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        keyUsageService.recordWithFallback(dto.getUserId(), dto.getKeyId(),
                dto.getCallCount(), dto.getTokenIn(), dto.getTokenOut());
        return R.ok();
    }

    /**
     * ai-service 简历解析结果回调（M11）：status=1 落 parsed_content / status=2 落 error_msg
     */
    @PostMapping("/resumes/parse-result")
    public R<Void> applyParseResult(@Valid @RequestBody ResumeParseResultDTO dto,
                                    @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        resumeService.applyParseResult(dto);
        return R.ok();
    }

    /**
     * 生效简历解析结果（interview 组卷加权与项目面注入用，03 文档 §1.5）；
     * 无生效简历时 data=null（调用方降级为普通组卷）
     */
    @GetMapping("/resumes/active")
    public R<ActiveResumeVO> activeResume(@RequestParam Long userId,
                                          @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        return R.ok(resumeService.activeResume(userId));
    }
}
