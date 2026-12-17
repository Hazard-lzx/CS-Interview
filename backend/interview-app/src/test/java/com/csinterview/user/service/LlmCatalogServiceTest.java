package com.csinterview.user.service;

import com.csinterview.common.pojo.user.vo.LlmCatalogVO;
import com.csinterview.user.config.LlmCatalogProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmCatalogServiceTest {

    @Test
    void exposesConfiguredPlatformsAndResolvesIndexedBaseUrl() {
        LlmCatalogService service = serviceWith(provider("deepseek", "DeepSeek", "https://api.deepseek.com/v1"));

        LlmCatalogVO catalog = service.getCatalog();

        assertEquals(1, catalog.getProviders().size());
        assertEquals("deepseek", catalog.getProviders().get(0).getId());
        assertEquals("DeepSeek", catalog.getProviders().get(0).getName());
        assertEquals("https://api.deepseek.com/v1", catalog.getProviders().get(0).getBaseUrl());
        assertTrue(service.supports("deepseek"));
        assertFalse(service.supports("custom"));
        assertEquals("https://api.deepseek.com/v1", service.baseUrlFor("deepseek"));
        assertNull(service.baseUrlFor("missing"));
    }

    @Test
    void responseMutationDoesNotChangeInternalCatalog() {
        LlmCatalogService service = serviceWith(provider("deepseek", "DeepSeek", "https://api.deepseek.com/v1"));

        LlmCatalogVO first = service.getCatalog();
        first.getProviders().get(0).setBaseUrl("http://127.0.0.1/private");
        first.getProviders().clear();

        assertEquals(1, service.getCatalog().getProviders().size());
        assertEquals("https://api.deepseek.com/v1", service.baseUrlFor("deepseek"));
    }

    @Test
    void rejectsEmptyOrDuplicateProviders() {
        assertThrows(IllegalStateException.class,
                () -> new LlmCatalogService(new LlmCatalogProperties()));

        assertThrows(IllegalStateException.class, () -> serviceWith(
                provider("deepseek", "DeepSeek", "https://api.deepseek.com/v1"),
                provider("deepseek", "Duplicate", "https://example.com/v1")));
    }

    @Test
    void rejectsInvalidBaseUrl() {
        for (String invalid : List.of("not-a-url", "https:// ", "ftp://example.com/v1")) {
            assertThrows(IllegalStateException.class,
                    () -> serviceWith(provider("deepseek", "DeepSeek", invalid)));
        }
    }

    private static LlmCatalogProperties.Provider provider(String id, String name, String baseUrl) {
        LlmCatalogProperties.Provider provider = new LlmCatalogProperties.Provider();
        provider.setId(id);
        provider.setName(name);
        provider.setBaseUrl(baseUrl);
        return provider;
    }

    private static LlmCatalogService serviceWith(LlmCatalogProperties.Provider... providers) {
        LlmCatalogProperties properties = new LlmCatalogProperties();
        properties.setProviders(new ArrayList<>(List.of(providers)));
        return new LlmCatalogService(properties);
    }
}
