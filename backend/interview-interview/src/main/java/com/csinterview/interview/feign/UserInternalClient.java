package com.csinterview.interview.feign;

import com.csinterview.common.pojo.user.vo.ActiveResumeVO;
import com.csinterview.common.pojo.user.vo.KeyResolveVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import static com.csinterview.common.constant.CommonConstants.HEADER_INTERNAL_TOKEN;

/**
 * user 服务内部接口客户端（M7 上下文包 §3.5）：解析 BYOK 四要素组装 X-AI-* Header；
 * M11 新增生效简历查询（组卷加权与项目面注入）。
 *
 * url 留空走 Nacos 服务发现（lb://interview-user）；
 * 本机联调可用 USER_SERVICE_URL 指定直连地址。
 */
@FeignClient(name = "interview-user", url = "${user.service.url:}")
public interface UserInternalClient {

    /**
     * 解析用户默认 Key（内部 Feign 契约，X-Internal-Token 鉴权）
     *
     * @return {keyId, provider, apiKey, baseUrl, modelName}
     */
    @GetMapping("/internal/keys/resolve")
    R<KeyResolveVO> resolveKey(@RequestParam("userId") Long userId,
                               @RequestParam("usage") String usage,
                               @RequestHeader(HEADER_INTERNAL_TOKEN) String token);

    /**
     * 生效简历解析结果（M11）：{resumeId, content(P10 结构化 JSON)}
     * 或 data=null（无生效简历，调用方降级普通组卷）
     */
    @GetMapping("/internal/resumes/active")
    R<ActiveResumeVO> activeResume(@RequestParam("userId") Long userId,
                                   @RequestHeader(HEADER_INTERNAL_TOKEN) String token);
}
