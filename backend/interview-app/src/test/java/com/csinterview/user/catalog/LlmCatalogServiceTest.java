package com.csinterview.user.catalog;

import com.csinterview.common.pojo.user.vo.LlmCatalogVO;
import com.csinterview.user.config.ByokProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmCatalogServiceTest {

    @TempDir
    Path tempDir;

    private static final String CATALOG_V1 = """
            {
              "version": 1,
              "providers": [
                {
                  "id": "deepseek",
                  "name": "DeepSeek",
                  "baseUrl": "https://api.deepseek.com/v1",
                  "models": [
                    {"id": "deepseek-chat", "name": "Chat", "recommended": true,
                     "inputPricePerM": 2.0, "outputPricePerM": 8.0,
                     "aliases": ["deepseek-v3"]}
                  ]
                }
              ]
            }
            """;

    private static final String CATALOG_V2 = """
            {
              "version": 2,
              "providers": [
                {
                  "id": "deepseek",
                  "name": "DeepSeek",
                  "baseUrl": "https://api.deepseek.com/v1",
                  "models": [
                    {"id": "deepseek-v4", "name": "V4", "recommended": true,
                     "inputPricePerM": 3.0, "outputPricePerM": 9.0,
                     "aliases": ["deepseek-chat"]}
                  ]
                }
              ]
            }
            """;

    @Test
    void classpathCatalogIsAvailable() {
        LlmCatalogService service = new LlmCatalogService(new ObjectMapper(), new ByokProperties());
        LlmCatalogVO catalog = service.getCatalog();

        assertTrue(catalog.getVersion() >= 1);
        assertTrue(catalog.getProviders().size() >= 6);
        assertEquals("deepseek-chat", service.defaultModelId("deepseek"));
        assertEquals("https://api.deepseek.com/v1", service.defaultBaseUrl("deepseek"));
    }

    @Test
    void aliasNormalizesToCanonicalModel() {
        LlmCatalogService service = serviceWithCatalog(CATALOG_V1);

        assertEquals("deepseek-chat", service.normalizeModelId("deepseek", "deepseek-v3"));
        assertEquals("deepseek-chat", service.normalizeModelId("deepseek", "DEEPSEEK-CHAT"));
        assertNull(service.normalizeModelId("deepseek", "not-a-model"));
        assertEquals("not-a-model", service.canonicalOrOriginal("deepseek", "not-a-model"));
        assertTrue(service.supports("custom"));
    }

    @Test
    void externalFileReloadsOnChange() throws Exception {
        Path file = tempDir.resolve("llm-providers.json");
        Files.writeString(file, CATALOG_V1);
        LlmCatalogService service = serviceWithCatalog(file);

        assertEquals(1, service.getCatalog().getVersion());
        assertEquals("deepseek-chat", service.defaultModelId("deepseek"));

        // 覆盖内容并推进 mtime，模拟运维直接改文件
        Files.writeString(file, CATALOG_V2);
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 2_000));

        assertEquals(2, service.getCatalog().getVersion());
        assertEquals("deepseek-v4", service.defaultModelId("deepseek"));
    }

    @Test
    void invalidReloadKeepsLastGoodVersion() throws Exception {
        Path file = tempDir.resolve("llm-providers.json");
        Files.writeString(file, CATALOG_V1);
        LlmCatalogService service = serviceWithCatalog(file);
        assertEquals(1, service.getCatalog().getVersion());

        Files.writeString(file, "{ this is not json");
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 2_000));

        // 坏文件不抛到调用方，继续使用上一版
        assertEquals(1, service.getCatalog().getVersion());
    }

    @Test
    void invalidCatalogFailsAtStartup() throws Exception {
        Path file = tempDir.resolve("llm-providers.json");
        Files.writeString(file, """
                {"version": 1, "providers": [
                  {"id": "x", "name": "X", "baseUrl": "https://x", "models": []}
                ]}
                """);
        LlmCatalogService service = serviceWithCatalog(file);

        assertThrows(IllegalStateException.class, service::getCatalog);
    }

    private LlmCatalogService serviceWithCatalog(String json) {
        try {
            Path file = tempDir.resolve("llm-providers.json");
            Files.writeString(file, json);
            return serviceWithCatalog(file);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private LlmCatalogService serviceWithCatalog(Path file) {
        ByokProperties properties = new ByokProperties();
        properties.setCatalogPath(file.toString());
        return new LlmCatalogService(new ObjectMapper(), properties);
    }
}
