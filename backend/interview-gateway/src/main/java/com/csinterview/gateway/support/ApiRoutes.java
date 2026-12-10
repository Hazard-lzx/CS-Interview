package com.csinterview.gateway.support;

import org.springframework.util.AntPathMatcher;

import java.util.Set;

/**
 * 网关路径分类
 */
public final class ApiRoutes {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private ApiRoutes() {
    }

    /**
     * 免认证白名单：精确路径匹配。
     *
     * <p>刻意不用前缀匹配——/api/auth/ 下新增管理类接口（如 admin/reset）
     * 不会自动获得免认证资格；logout 也刻意不在白名单：登出需要网关校验
     * access token（防止盲拉黑他人 refreshToken），服务端从透传的
     * Authorization header 取 token 拉黑。</p>
     */
    private static final Set<String> AUTH_WHITELIST = Set.of(
            "/api/auth/register",
            "/api/auth/login",
            "/api/auth/refresh"
    );

    public static boolean isAuthWhitelist(String path) {
        return AUTH_WHITELIST.contains(path);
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
