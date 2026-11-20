package com.csinterview.user.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Kafka 生产：简历解析请求（ai.resume.parse，M11）。
 *
 * <p>载荷 {resumeId, userId, fileName, text}（Java 侧已提取纯文本，ai-service 不碰文件）。
 * 与报告生成不同，此处发送结果决定落库状态——同步等待 5s，失败由调用方置
 * parse_status=2 并回传错误，避免简历停留在「解析中」。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResumeParseProducer {

    public static final String TOPIC_RESUME_PARSE = "ai.resume.parse";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    /** 发送解析请求；成功 true（失败异常由调用方处理） */
    public void sendResumeParse(long resumeId, long userId, String fileName, String text) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("resumeId", resumeId);
        payload.put("userId", userId);
        payload.put("fileName", fileName);
        payload.put("text", text);
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("解析请求序列化失败", e);
        }
        try {
            // 同步等待（max.block.ms=5000 兜底）：上传接口明确告知解析是否已受理
            kafkaTemplate.send(TOPIC_RESUME_PARSE, String.valueOf(userId), json)
                    .get(5, TimeUnit.SECONDS);
            log.info("send ai.resume.parse ok, resumeId={} userId={}", resumeId, userId);
        } catch (Exception e) {
            log.error("send ai.resume.parse failed, resumeId={}", resumeId, e);
            throw new IllegalStateException("解析请求发送失败", e);
        }
    }
}
