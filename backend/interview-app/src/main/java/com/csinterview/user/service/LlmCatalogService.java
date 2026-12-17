package com.csinterview.user.service;

import com.csinterview.common.pojo.user.vo.LlmCatalogVO;
import com.csinterview.common.pojo.user.vo.LlmProviderVO;
import com.csinterview.user.config.LlmCatalogProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动时加载并校验平台目录，运行期间只提供查询。
 */
@Service
public class LlmCatalogService {

    private final List<Platform> platforms;
    private final Map<String, Platform> platformById;

    /**
     * 启动时从配置加载所有平台并构建索引；
     * providers 为空、含空项或 id 重复时直接抛异常，阻断启动。
     */
    public LlmCatalogService(LlmCatalogProperties properties) {
        List<LlmCatalogProperties.Provider> configured =
                properties == null ? null : properties.getProviders();
        if (configured == null || configured.isEmpty()) {
            throw new IllegalStateException("byok.catalog.providers 不能为空");
        }

        List<Platform> loaded = new ArrayList<>();
        Map<String, Platform> index = new LinkedHashMap<>();
        for (LlmCatalogProperties.Provider provider : configured) {
            if (provider == null) {
                throw new IllegalStateException("byok.catalog.providers 不能包含空项");
            }
            String id = requireText(provider.getId(), "provider.id");
            String name = requireText(provider.getName(), "provider.name");
            String baseUrl = requireText(provider.getBaseUrl(), "provider.baseUrl");
            validateBaseUrl(baseUrl, id);
            if (index.containsKey(id)) {
                throw new IllegalStateException("provider.id 重复: " + id);
            }

            Platform platform = new Platform(id, name, baseUrl);
            loaded.add(platform);
            index.put(id, platform);
        }

        this.platforms = List.copyOf(loaded);
        this.platformById = Map.copyOf(index);
    }

    /** 将内部平台列表转换为目录 VO 返回 */
    public LlmCatalogVO getCatalog() {
        List<LlmProviderVO> providers = platforms.stream().map(platform -> {
            LlmProviderVO vo = new LlmProviderVO();
            vo.setId(platform.id());
            vo.setName(platform.name());
            vo.setBaseUrl(platform.baseUrl());
            return vo;
        }).toList();

        LlmCatalogVO catalog = new LlmCatalogVO();
        catalog.setProviders(new ArrayList<>(providers));
        return catalog;
    }



    /* ---------- 内部方法 ---------- */

    public boolean supports(String providerId) {
        return platformById.containsKey(providerId);
    }

    public String baseUrlFor(String providerId) {
        Platform platform = platformById.get(providerId);
        return platform == null ? null : platform.baseUrl();
    }

    private static String requireText(String value, String field) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(field + " 不能为空");
        }
        return value;
    }

    private static void validateBaseUrl(String value, String providerId) {
        if (!value.equals(value.trim())) {
            throw new IllegalStateException("provider.baseUrl 不能包含首尾空白: " + providerId);
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                    || !StringUtils.hasText(uri.getHost())) {
                throw new IllegalStateException("provider.baseUrl 必须是合法的 http(s) 地址: " + providerId);
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("provider.baseUrl 必须是合法的 http(s) 地址: " + providerId, e);
        }
    }

    /** 平台配置项：ID + 名称 + Base URL */
    private record Platform(String id, String name, String baseUrl) {
    }
}
