package com.csinterview.user.catalog;

import com.csinterview.common.pojo.user.vo.LlmCatalogVO;
import com.csinterview.common.pojo.user.vo.LlmModelVO;
import com.csinterview.common.pojo.user.vo.LlmProviderVO;
import com.csinterview.user.config.ByokProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * LLM 模型目录：provider / model / 价格 / 推荐 / 别名。
 *
 * <p>加载顺序：</p>
 * <ol>
 *   <li>{@code byok.catalog-path}（或环境变量 LLM_CATALOG_PATH）指向的外部文件；</li>
 *   <li>未配置 / 文件不存在时回退 classpath:llm-providers.json。</li>
 * </ol>
 *
 * <p>热加载：外部文件按 lastModified + size 检测，变更后下次请求自动重载；
 * 解析失败保留上一版，不影响正在运行的服务。</p>
 */
@Slf4j
@Service
public class LlmCatalogService {

    public static final String CUSTOM_PROVIDER = "custom";

    private static final String DEFAULT_CLASSPATH = "llm-providers.json";

    private final ObjectMapper objectMapper;
    private final ByokProperties properties;
    private final Object reloadLock = new Object();

    private volatile Snapshot snapshot;

    public LlmCatalogService(ObjectMapper objectMapper, ByokProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @PostConstruct
    public void init() {
        getCatalog();
    }

    public LlmCatalogVO getCatalog() {
        maybeReload();
        Snapshot current = snapshot;
        if (current == null) {
            synchronized (reloadLock) {
                if (snapshot == null) {
                    snapshot = loadAndValidate();
                }
                current = snapshot;
            }
        }
        return current.catalog();
    }

    public boolean supports(String providerId) {
        return CUSTOM_PROVIDER.equals(providerId) || findProvider(providerId) != null;
    }

    public LlmProviderVO findProvider(String providerId) {
        if (!StringUtils.hasText(providerId)) {
            return null;
        }
        for (LlmProviderVO provider : getCatalog().getProviders()) {
            if (providerId.equals(provider.getId())) {
                return provider;
            }
        }
        return null;
    }

    public String defaultBaseUrl(String providerId) {
        LlmProviderVO provider = findProvider(providerId);
        return provider == null ? null : provider.getBaseUrl();
    }

    /** 推荐模型优先，否则取第一个 */
    public String defaultModelId(String providerId) {
        LlmProviderVO provider = findProvider(providerId);
        if (provider == null || provider.getModels() == null || provider.getModels().isEmpty()) {
            return null;
        }
        for (LlmModelVO model : provider.getModels()) {
            if (Boolean.TRUE.equals(model.getRecommended())) {
                return model.getId();
            }
        }
        return provider.getModels().get(0).getId();
    }

    /** 精确 id → 忽略大小写 id → 别名；找不到返回 null */
    public LlmModelVO findModel(String providerId, String modelId) {
        LlmProviderVO provider = findProvider(providerId);
        if (provider == null || !StringUtils.hasText(modelId)) {
            return null;
        }
        List<LlmModelVO> models = provider.getModels();
        for (LlmModelVO model : models) {
            if (modelId.equals(model.getId())) {
                return model;
            }
        }
        for (LlmModelVO model : models) {
            if (modelId.equalsIgnoreCase(model.getId())) {
                return model;
            }
            for (String alias : safeAliases(model)) {
                if (modelId.equalsIgnoreCase(alias)) {
                    return model;
                }
            }
        }
        return null;
    }

    /** 空模型名取默认；未知模型返回 null（custom 不调用本方法） */
    public String normalizeModelId(String providerId, String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return defaultModelId(providerId);
        }
        LlmModelVO model = findModel(providerId, modelId);
        return model == null ? null : model.getId();
    }

    /** 能识别就返回规范 id，否则保留原值（用于历史数据展示与解析） */
    public String canonicalOrOriginal(String providerId, String modelId) {
        String normalized = normalizeModelId(providerId, modelId);
        return normalized == null ? modelId : normalized;
    }

    /* ---------------- 加载与热更新 ---------------- */

    private void maybeReload() {
        ExternalSource source = resolveExternalSource();
        if (source == null) {
            return;
        }
        Snapshot current = snapshot;
        if (current == null) {
            return; // 首次加载统一走 getCatalog() → loadAndValidate()
        }
        if (source.path().toString().equals(current.source())
                && current.external()
                && source.lastModified() == current.lastModified()
                && source.size() == current.size()) {
            return;
        }
        synchronized (reloadLock) {
            Snapshot latest = snapshot;
            if (latest != null
                    && latest.external()
                    && source.path().toString().equals(latest.source())
                    && source.lastModified() == latest.lastModified()
                    && source.size() == latest.size()) {
                return;
            }
            try {
                LlmCatalogVO catalog = readFile(source.path());
                validate(catalog);
                snapshot = new Snapshot(catalog, source.path().toString(),
                        source.lastModified(), source.size(), true);
                log.info("LLM 模型目录已热加载: path={} version={} providers={}",
                        source.path(), catalog.getVersion(), catalog.getProviders().size());
            } catch (Exception e) {
                // 保留上一版，避免一份坏 JSON 把在线服务打挂
                log.error("LLM 模型目录热加载失败，继续使用上一版: path={}", source.path(), e);
            }
        }
    }

    private Snapshot loadAndValidate() {
        ExternalSource source = resolveExternalSource();
        if (source != null) {
            try {
                LlmCatalogVO catalog = readFile(source.path());
                validate(catalog);
                log.info("LLM 模型目录加载完成: path={} version={} providers={}",
                        source.path(), catalog.getVersion(), catalog.getProviders().size());
                return new Snapshot(catalog, source.path().toString(),
                        source.lastModified(), source.size(), true);
            } catch (Exception e) {
                throw new IllegalStateException("LLM 模型目录文件非法: " + source.path(), e);
            }
        }

        LlmCatalogVO catalog;
        try (InputStream in = new ClassPathResource(DEFAULT_CLASSPATH).getInputStream()) {
            catalog = objectMapper.readValue(in, LlmCatalogVO.class);
        } catch (IOException e) {
            throw new IllegalStateException("classpath:" + DEFAULT_CLASSPATH + " 加载失败", e);
        }
        validate(catalog);
        log.info("LLM 模型目录加载完成: source=classpath:{} version={} providers={}",
                DEFAULT_CLASSPATH, catalog.getVersion(), catalog.getProviders().size());
        return new Snapshot(catalog, "classpath:" + DEFAULT_CLASSPATH, -1L, -1L, false);
    }

    private LlmCatalogVO readFile(Path path) throws IOException {
        return objectMapper.readValue(Files.readAllBytes(path), LlmCatalogVO.class);
    }

    private ExternalSource resolveExternalSource() {
        String configured = properties.getCatalogPath();
        if (!StringUtils.hasText(configured) || configured.startsWith("classpath:")) {
            return null;
        }
        Path path = Path.of(configured).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return new ExternalSource(path, Files.getLastModifiedTime(path).toMillis(), Files.size(path));
        } catch (IOException e) {
            log.warn("读取 LLM 模型目录文件状态失败: path={}", path, e);
            return null;
        }
    }

    private void validate(LlmCatalogVO catalog) {
        if (catalog == null || catalog.getProviders() == null || catalog.getProviders().isEmpty()) {
            throw new IllegalStateException("providers 不能为空");
        }
        Set<String> providerIds = new HashSet<>();
        for (LlmProviderVO provider : catalog.getProviders()) {
            requireText(provider.getId(), "provider.id");
            requireText(provider.getName(), "provider.name");
            requireText(provider.getBaseUrl(), "provider.baseUrl");
            if (!provider.getBaseUrl().matches("^https?://.+")) {
                throw new IllegalStateException("provider.baseUrl 必须是 http(s): " + provider.getId());
            }
            if (CUSTOM_PROVIDER.equals(provider.getId())) {
                throw new IllegalStateException("custom 是保留 provider id，不能写进目录");
            }
            if (!providerIds.add(provider.getId())) {
                throw new IllegalStateException("provider.id 重复: " + provider.getId());
            }
            if (provider.getModels() == null || provider.getModels().isEmpty()) {
                throw new IllegalStateException("provider.models 不能为空: " + provider.getId());
            }

            Set<String> modelIds = new HashSet<>();
            for (LlmModelVO model : provider.getModels()) {
                requireText(model.getId(), "model.id");
                requireText(model.getName(), "model.name");
                if (!modelIds.add(model.getId())) {
                    throw new IllegalStateException("model.id 重复: " + provider.getId() + "/" + model.getId());
                }
                requirePrice(model.getInputPricePerM(), provider.getId(), model.getId(), "inputPricePerM");
                requirePrice(model.getOutputPricePerM(), provider.getId(), model.getId(), "outputPricePerM");
            }
            Set<String> aliases = new HashSet<>();
            for (LlmModelVO model : provider.getModels()) {
                for (String alias : safeAliases(model)) {
                    requireText(alias, "model.aliases");
                    if (modelIds.contains(alias)) {
                        throw new IllegalStateException("alias 与模型 id 冲突: " + provider.getId() + "/" + alias);
                    }
                    if (!aliases.add(alias)) {
                        throw new IllegalStateException("alias 重复: " + provider.getId() + "/" + alias);
                    }
                }
            }
        }
    }

    private static void requireText(String value, String field) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(field + " 不能为空");
        }
    }

    private static void requirePrice(Double value, String providerId, String modelId, String field) {
        if (value != null && value < 0) {
            throw new IllegalStateException(field + " 不能为负数: " + providerId + "/" + modelId);
        }
    }

    private static List<String> safeAliases(LlmModelVO model) {
        return model.getAliases() == null ? List.of() : model.getAliases();
    }

    private record ExternalSource(Path path, long lastModified, long size) {
    }

    private record Snapshot(LlmCatalogVO catalog, String source, long lastModified, long size, boolean external) {
    }
}
