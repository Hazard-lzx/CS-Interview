package com.csinterview.interview.service;

import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.pojo.user.vo.KeyResolveVO;
import com.csinterview.user.config.AiServiceProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static com.csinterview.common.constant.CommonConstants.HEADER_AI_BASE_URL;
import static com.csinterview.common.constant.CommonConstants.HEADER_AI_KEY;
import static com.csinterview.common.constant.CommonConstants.HEADER_AI_KEY_ID;
import static com.csinterview.common.constant.CommonConstants.HEADER_AI_MODEL;
import static com.csinterview.common.constant.CommonConstants.HEADER_AI_PROVIDER;
import static com.csinterview.common.constant.CommonConstants.HEADER_INTERNAL_TOKEN;
import static com.csinterview.common.constant.CommonConstants.HEADER_USER_ID;

/**
 * ai-service 面试编排客户端。
 *
 * SSE 接口（/start /message /end /code-result）用 JDK HttpClient 直发，
 * 返回 HttpResponse&lt;InputStream&gt;，由调用方逐行消费并关闭
 * （RestClient.exchange 会在 lambda 返回后关闭响应流，故不用）。
 * /state 为同步 JSON（RestClient）。
 *
 * BYOK Key 明文仅存在于请求 Header 与内存，严禁落日志/落库。
 */
@Slf4j
@Component
public class AiInterviewClient {

    private final AiServiceProperties properties;
    private final String internalToken;
    private final RestClient restClient;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public AiInterviewClient(AiServiceProperties properties,
                             InternalTokenProperties internalToken,
                             ObjectMapper objectMapper) {
        this.properties = properties;
        this.internalToken = internalToken.getToken();
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                // uvicorn 不支持 h2c，JDK HttpClient 默认 HTTP/2 会 Invalid HTTP request
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    /** 启动/恢复面试（SSE 开场白或断点摘要回放）。body 含 preselectedQuestions */
    public HttpResponse<InputStream> start(Map<String, Object> body, KeyResolveVO key, long userId) {
        return postSse("/ai/interview/start", body, key, userId);
    }

    /** 用户发言（SSE 回复） */
    public HttpResponse<InputStream> message(String threadId, String content, String requestId,
                                             KeyResolveVO key, long userId) {
        return postSse("/ai/interview/" + threadId + "/message",
                Map.of("content", content, "requestId", requestId), key, userId);
    }

    /** 主动结束（SSE 收尾） */
    public HttpResponse<InputStream> end(String threadId, KeyResolveVO key, long userId) {
        return postSse("/ai/interview/" + threadId + "/end", Map.of(), key, userId);
    }

    /** 算法题判题结果回填（判题完成后触发 AI 点评） */
    public HttpResponse<InputStream> codeResult(String threadId, Map<String, Object> body,
                                                 KeyResolveVO key, long userId) {
        return postSse("/ai/interview/" + threadId + "/code-result", body, key, userId);
    }

    /** 查询图当前阶段摘要（断线恢复用，非 SSE） */
    public Map<String, Object> state(String threadId, long userId) {
        return restClient.get()
                .uri("/ai/interview/{threadId}/state", threadId)
                .header(HEADER_INTERNAL_TOKEN, internalToken)
                .header(HEADER_USER_ID, String.valueOf(userId))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    /** POST SSE 接口：JDK HttpClient 直发，返回响应流（调用方消费并关闭） */
    private HttpResponse<InputStream> postSse(String path, Map<String, Object> body,
                                               KeyResolveVO key, long userId) {
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new UncheckedIOException(new IOException("请求体序列化失败", e));
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(properties.getBaseUrl() + path))
                .header(HEADER_INTERNAL_TOKEN, internalToken)
                .header(HEADER_USER_ID, String.valueOf(userId))
                .header(HEADER_AI_PROVIDER, key.getProvider())
                .header(HEADER_AI_KEY, key.getApiKey())
                .header(HEADER_AI_MODEL, key.getModelName())
                .header(HEADER_AI_BASE_URL, key.getBaseUrl())
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        // keyId 为 null 时不传（FastAPI int 解析 "null" 会 422）；无 keyId 则 ai-service 跳过用量回传
        if (key.getKeyId() != null) {
            builder.header(HEADER_AI_KEY_ID, String.valueOf(key.getKeyId()));
        }
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(json)).build();
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("请求被中断", e));
        }
    }
}

