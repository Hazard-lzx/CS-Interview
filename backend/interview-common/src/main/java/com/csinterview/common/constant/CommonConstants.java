package com.csinterview.common.constant;

/**
 * 全局常量：Header 约定
 */
public final class CommonConstants {

    private CommonConstants() {
    }

    /* ---------- 认证与链路透传 Header（网关 → 下游） ---------- */
    /** 网关校验通过后写入的用户 ID */
    public static final String HEADER_USER_ID = "X-User-Id";
    /** 网关校验通过后写入的用户角色（0学生 1管理员） */
    public static final String HEADER_USER_ROLE = "X-User-Role";
    /** 全链路追踪 ID（网关生成，响应头回写） */
    public static final String HEADER_TRACE_ID = "X-Trace-Id";
    /** 客户端真实 IP（网关注入，清除外部的同名伪造头；登录失败 IP 维度锁定用） */
    public static final String HEADER_CLIENT_IP = "X-Client-IP";

    /* ---------- ai-service 内网鉴权 Header ---------- */
    /** 服务间共享密钥 */
    public static final String HEADER_INTERNAL_TOKEN = "X-Internal-Token";

    /* ---------- BYOK 四要素 Header（interview → ai-service） ---------- */
    public static final String HEADER_AI_PROVIDER = "X-AI-Provider";
    public static final String HEADER_AI_KEY = "X-AI-Key";
    public static final String HEADER_AI_MODEL = "X-AI-Model";
    public static final String HEADER_AI_BASE_URL = "X-AI-Base-Url";

    /* ---------- Key 主键（ai-service 用量回传与流式通道透传） ---------- */
    public static final String HEADER_AI_KEY_ID = "X-AI-Key-Id";

    /* ---------- 用户角色 ---------- */
    public static final int ROLE_STUDENT = 0;
    public static final int ROLE_ADMIN = 1;

    /* ---------- 认证黑名单（登出/刷新轮换后 Token 拉黑，网关与 user 服务共用的 Redis key） ---------- */
    /** key = auth:blacklist:{sha256hex(token)}，value = userId，TTL = Token 剩余有效期 */
    public static final String AUTH_BLACKLIST_PREFIX = "auth:blacklist:";
}
