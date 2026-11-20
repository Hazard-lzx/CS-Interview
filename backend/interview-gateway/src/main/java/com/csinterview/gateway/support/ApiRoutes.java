package com.csinterview.gateway.support;

import org.springframework.util.AntPathMatcher;

/**
 * 网关路径分类（docs/03-接口契约.md §7 路由表）
 */
public final class ApiRoutes {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private ApiRoutes() {
    }

    /**
     * 免认证白名单：/api/auth/**
     */
    public static boolean isAuthWhitelist(String path) {
        return path.startsWith("/api/auth/");
    }

    /**
     * AI 相关接口（BYOK 防滥用，配额更严）：Key 连通测试 + 面试全流程 + 简答 AI 评分
     */
    public static boolean isAiRelated(String path) {
        return path.startsWith("/api/interviews/")
                || MATCHER.match("/api/keys/*/test", path)
                || path.equals("/api/quiz/submit/essay");
    }
}
