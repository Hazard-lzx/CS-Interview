package com.csinterview.interview.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSE 通道注册表：进程内 Map<sessionId, SseEmitter>，key 为会话 ID。
 *
 * - 同一 session 重复连 stream 先关旧 emitter（防重复推送）
 * - 客户端断开（onCompletion/onError/onTimeout）自动移除
 * - 15s 心跳 ping（与 ai-service 内部 ping 独立，保活前端连接）
 * - 单实例部署设计；多实例需 Redis pub/sub（预留方案）
 */
@Slf4j
@Component
public class SseEmitterManager {

    /** SSE 连接超时（30min，与网关 response-timeout 一致） */
    private static final long TIMEOUT_MS = 30 * 60 * 1000L;

    private final Map<Long, SseEmitter> emitters = new ConcurrentHashMap<>();

    /**
     * 注册/替换 emitter。先关闭旧 emitter（若有）。
     *
     * @param onDisconnect 客户端断开时回调（取消上游 ai-service 消费）
     */
    public SseEmitter register(long sessionId, Runnable onDisconnect) {
        SseEmitter old = emitters.remove(sessionId);
        if (old != null) {
            log.debug("session={} 重复连 stream，关闭旧 emitter", sessionId);
            old.complete();
        }
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        Runnable cleanup = () -> {
            // 仅移除自己：旧连接的完成/错误回调可能晚于新连接注册，
            // 无条件 remove(sessionId) 会把刚注册的新 emitter 误删，导致新页面收不到任何事件
            emitters.remove(sessionId, emitter);
            if (onDisconnect != null) {
                onDisconnect.run();
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());
        emitters.put(sessionId, emitter);
        return emitter;
    }

    /** 向指定 session 推送事件（emitter 不存在则静默丢弃） */
    public void send(long sessionId, String event, Object data) {
        SseEmitter emitter = emitters.get(sessionId);
        if (emitter == null) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (IOException | IllegalStateException e) {
            log.debug("session={} emitter 已断开，事件 {} 丢弃: {}", sessionId, event, e.getMessage());
            // 只清理当前这个 emitter，避免误删并发注册的新连接
            emitters.remove(sessionId, emitter);
        }
    }

    /** 15s 心跳（保活前端连接，防代理/网关 idle 超时） */
    @Scheduled(fixedRate = 15000)
    public void heartbeat() {
        emitters.forEach((sessionId, emitter) -> {
            try {
                emitter.send(SseEmitter.event().name("ping").data(""));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(sessionId, emitter);
            }
        });
    }

    public boolean isConnected(long sessionId) {
        return emitters.containsKey(sessionId);
    }

    /** 主动结束通道（初始化失败等场景，避免前端连接悬挂） */
    public void complete(long sessionId) {
        SseEmitter emitter = emitters.remove(sessionId);
        if (emitter != null) {
            try {
                emitter.complete();
            } catch (Exception e) {
                log.debug("session={} emitter 已结束: {}", sessionId, e.getMessage());
            }
        }
    }
}
