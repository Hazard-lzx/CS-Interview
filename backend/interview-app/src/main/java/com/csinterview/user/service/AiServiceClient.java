package com.csinterview.user.service;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.vo.KeyTestResultVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.user.config.AiServiceProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * ai-service 内网客户端（X-Internal-Token 鉴权，不经网关）
 */
@Slf4j
@Component
public class AiServiceClient {

    private final AiServiceProperties properties;
    private final String internalToken;
    private final RestClient restClient;

    public AiServiceClient(AiServiceProperties properties,
                           InternalTokenProperties internalToken) {
        this.properties = properties;
        this.internalToken = internalToken.getToken();
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder()
                        // uvicorn 等服务不支持 h2c 升级，JDK HttpClient 默认 HTTP/2 会产生 Invalid HTTP request
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build());
        requestFactory.setReadTimeout(properties.getReadTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Key 连通性测试：由 ai-service 用该 Key 发一次最小补全
     */
    public KeyTestResultVO testKey(String provider, String apiKey, String baseUrl, String modelName) {
        Map<String, String> body = new HashMap<>();
        body.put("provider", provider);
        body.put("apiKey", apiKey);
        body.put("baseUrl", baseUrl);
        body.put("modelName", modelName);
        R<KeyTestResultVO> response;
        try {
            response = restClient.post()
                    .uri("/ai/keys/test")
                    .header(CommonConstants.HEADER_INTERNAL_TOKEN, internalToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
        } catch (ResourceAccessException e) {
            log.error("ai-service 不可达 url={} reason={}", properties.getBaseUrl(), e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "AI 服务暂时不可用，请稍后再试");
        } catch (RestClientResponseException e) {
            log.error("ai-keys-test 调用失败 status={} body={}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new BizException(ErrorCode.LLM_UPSTREAM_ERROR);
        }
        if (response == null || !response.isOk() || response.getData() == null) {
            throw new BizException(ErrorCode.LLM_UPSTREAM_ERROR);
        }
        return response.getData();
    }
}
