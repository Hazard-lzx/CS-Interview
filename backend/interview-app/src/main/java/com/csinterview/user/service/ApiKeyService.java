package com.csinterview.user.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.ApiKeySaveDTO;
import com.csinterview.common.pojo.user.dto.ApiKeyUpdateDTO;
import com.csinterview.common.pojo.user.entity.UserApiKey;
import com.csinterview.common.pojo.user.vo.ApiKeyVO;
import com.csinterview.common.pojo.user.vo.KeyResolveVO;
import com.csinterview.common.pojo.user.vo.KeyTestResultVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.user.catalog.LlmCatalogService;
import com.csinterview.user.crypto.AesGcmCrypto;
import com.csinterview.user.mapper.UserApiKeyMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * BYOK Key 管理：CRUD、AES-GCM 加解密、脱敏、连通性测试、默认 Key 解析
 */
@Slf4j
@Service
public class ApiKeyService {

    private final UserApiKeyMapper keyMapper;
    private final AesGcmCrypto crypto;
    private final AiServiceClient aiServiceClient;
    private final KeyUsageService keyUsageService;
    private final LlmCatalogService catalogService;

    public ApiKeyService(UserApiKeyMapper keyMapper, AesGcmCrypto crypto,
                         AiServiceClient aiServiceClient, KeyUsageService keyUsageService,
                         LlmCatalogService catalogService) {
        this.keyMapper = keyMapper;
        this.crypto = crypto;
        this.aiServiceClient = aiServiceClient;
        this.keyUsageService = keyUsageService;
        this.catalogService = catalogService;
    }

    /**
     * 列表（密钥脱敏：前3 + *** + 后4）
     */
    public List<ApiKeyVO> list(long userId) {
        List<UserApiKey> keys = keyMapper.selectList(Wrappers.<UserApiKey>lambdaQuery()
                .eq(UserApiKey::getUserId, userId)
                .orderByDesc(UserApiKey::getId));
        return keys.stream().map(k -> toVo(k, crypto.decrypt(k.getApiKeyCipher()))).toList();
    }

    @Transactional
    public ApiKeyVO create(long userId, ApiKeySaveDTO dto) {
        String provider = dto.getProvider();
        if (!catalogService.supports(provider)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "不支持的模型服务商: " + provider);
        }
        boolean custom = LlmCatalogService.CUSTOM_PROVIDER.equals(provider);

        String baseUrl = StringUtils.hasText(dto.getBaseUrl())
                ? dto.getBaseUrl() : catalogService.defaultBaseUrl(provider);
        String modelName = StringUtils.hasText(dto.getModelName())
                ? dto.getModelName() : catalogService.defaultModelId(provider);

        if (custom) {
            if (baseUrl == null) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "custom 渠道必须填写 baseUrl");
            }
            if (modelName == null) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "custom 渠道必须填写模型名");
            }
        } else {
            if (baseUrl == null) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型目录缺少该平台的 baseUrl: " + provider);
            }
            modelName = modelName == null ? null : modelName.trim();
            if (!StringUtils.hasText(modelName)) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型名不能为空");
            }
            // 允许用户填写目录外的新模型；命中目录或别名时归一为规范 id
            String canonical = catalogService.normalizeModelId(provider, modelName);
            if (canonical != null) {
                modelName = canonical;
            }
        }

        UserApiKey key = new UserApiKey();
        key.setUserId(userId);
        key.setProvider(provider);
        key.setLabel(StringUtils.hasText(dto.getLabel()) ? dto.getLabel() : provider);
        key.setApiKeyCipher(crypto.encrypt(dto.getApiKey()));
        key.setBaseUrl(baseUrl);
        key.setModelName(modelName);
        // 用户当前没有「默认且可用」的 Key 时，新建的 Key 自动成为默认，避免 AI 功能被锁死
        boolean hasUsableDefault = keyMapper.selectCount(Wrappers.<UserApiKey>lambdaQuery()
                .eq(UserApiKey::getUserId, userId)
                .eq(UserApiKey::getIsDefault, 1)
                .eq(UserApiKey::getStatus, 1)) > 0;
        boolean makeDefault = Boolean.TRUE.equals(dto.getIsDefault()) || !hasUsableDefault;
        key.setIsDefault(makeDefault ? 1 : 0);
        key.setStatus(1);
        if (makeDefault) {
            clearDefault(userId, null);
        }
        keyMapper.insert(key);
        log.info("新增 API Key keyId={} userId={} provider={} model={}",
                key.getId(), userId, key.getProvider(), key.getModelName());
        return toVo(key, dto.getApiKey());
    }

    @Transactional
    public ApiKeyVO update(long userId, long keyId, ApiKeyUpdateDTO dto) {
        UserApiKey key = requireOwned(userId, keyId);
        String provider = dto.getProvider() != null ? dto.getProvider() : key.getProvider();
        if (!catalogService.supports(provider)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "不支持的模型服务商: " + provider);
        }
        boolean custom = LlmCatalogService.CUSTOM_PROVIDER.equals(provider);
        boolean providerChanged = !provider.equals(key.getProvider());
        key.setProvider(provider);

        if (dto.getLabel() != null) {
            key.setLabel(dto.getLabel());
        }
        if (StringUtils.hasText(dto.getBaseUrl())) {
            key.setBaseUrl(dto.getBaseUrl());
        } else if (providerChanged) {
            key.setBaseUrl(catalogService.defaultBaseUrl(provider));
        }
        if (StringUtils.hasText(dto.getModelName())) {
            String modelName = dto.getModelName().trim();
            if (!custom) {
                // 允许目录外的新模型；命中目录或别名时归一为规范 id
                String canonical = catalogService.normalizeModelId(provider, modelName);
                if (canonical != null) {
                    modelName = canonical;
                }
            }
            key.setModelName(modelName);
        } else if (providerChanged || !StringUtils.hasText(key.getModelName())) {
            key.setModelName(catalogService.defaultModelId(provider));
        }
        if (custom) {
            if (!StringUtils.hasText(key.getBaseUrl())) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "custom 渠道必须填写 baseUrl");
            }
            if (!StringUtils.hasText(key.getModelName())) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "custom 渠道必须填写模型名");
            }
        } else if (!StringUtils.hasText(key.getBaseUrl()) || !StringUtils.hasText(key.getModelName())) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(),
                    "模型目录缺少该平台的默认配置: " + provider);
        }
        if (StringUtils.hasText(dto.getApiKey())) {
            key.setApiKeyCipher(crypto.encrypt(dto.getApiKey()));
        }
        if (Boolean.TRUE.equals(dto.getIsDefault()) && key.getIsDefault() != 1) {
            clearDefault(userId, keyId);
            key.setIsDefault(1);
        }
        keyMapper.updateById(key);
        UserApiKey latest = keyMapper.selectById(keyId);
        return toVo(latest, crypto.decrypt(latest.getApiKeyCipher()));
    }

    @Transactional
    public void delete(long userId, long keyId) {
        requireOwned(userId, keyId);
        keyMapper.deleteById(keyId);
        log.info("删除 API Key keyId={} userId={}", keyId, userId);
    }

    /**
     * 连通性测试：解密 → ai-service 发最小补全 → 回写测试结果 → 成功记用量
     */
    @Transactional
    public KeyTestResultVO test(long userId, long keyId) {
        UserApiKey key = requireOwned(userId, keyId);
        String plainKey = crypto.decrypt(key.getApiKeyCipher());
        KeyTestResultVO result = aiServiceClient.testKey(
                key.getProvider(), plainKey, key.getBaseUrl(), key.getModelName());

        boolean ok = Boolean.TRUE.equals(result.getOk());
        key.setLastTestAt(LocalDateTime.now());
        key.setLastTestOk(ok ? 1 : 0);
        key.setStatus(ok ? 1 : 0);
        keyMapper.updateById(key);

        if (ok) {
            long tokenIn = result.getTokenIn() == null ? 0 : result.getTokenIn();
            long tokenOut = result.getTokenOut() == null ? 0 : result.getTokenOut();
            keyUsageService.record(userId, keyId, 1, tokenIn, tokenOut);
        }
        log.info("API Key 连通测试 keyId={} ok={} latency={}ms", keyId, ok, result.getLatencyMs());
        return result;
    }

    /**
     * 解析用户默认可用 Key（内部接口，供 interview 服务组装 X-AI-* Header）
     */
    public KeyResolveVO resolveDefault(long userId) {
        UserApiKey key = keyMapper.selectOne(Wrappers.<UserApiKey>lambdaQuery()
                .eq(UserApiKey::getUserId, userId)
                .eq(UserApiKey::getIsDefault, 1)
                .eq(UserApiKey::getStatus, 1)
                .last("LIMIT 1"));
        if (key == null) {
            throw new BizException(ErrorCode.NOT_FOUND.getCode(), "未配置默认可用的 API Key");
        }
        KeyResolveVO vo = new KeyResolveVO();
        vo.setKeyId(key.getId());
        vo.setProvider(key.getProvider());
        vo.setApiKey(crypto.decrypt(key.getApiKeyCipher()));
        vo.setBaseUrl(key.getBaseUrl());
        // 历史别名 → 当前规范模型名；落库一次，后续请求不再重复迁移
        String canonicalModel = catalogService.canonicalOrOriginal(key.getProvider(), key.getModelName());
        if (canonicalModel != null && !canonicalModel.equals(key.getModelName())) {
            String previousModel = key.getModelName();
            key.setModelName(canonicalModel);
            keyMapper.updateById(key);
            log.info("API Key 模型别名迁移 keyId={} {} -> {}", key.getId(), previousModel, canonicalModel);
        }
        vo.setModelName(canonicalModel != null ? canonicalModel : key.getModelName());
        return vo;
    }

    /* ---------- 内部方法 ---------- */

    /** 清除同用户其他默认 Key；excludeKeyId 非 null 时排除自身 */
    private void clearDefault(long userId, Long excludeKeyId) {
        keyMapper.update(null, Wrappers.<UserApiKey>lambdaUpdate()
                .eq(UserApiKey::getUserId, userId)
                .eq(UserApiKey::getIsDefault, 1)
                .ne(excludeKeyId != null, UserApiKey::getId, excludeKeyId)
                .set(UserApiKey::getIsDefault, 0));
    }

    private UserApiKey requireOwned(long userId, long keyId) {
        UserApiKey key = keyMapper.selectById(keyId);
        if (key == null || key.getUserId() != userId) {
            // 不存在与无权一并 404，避免泄露他人 Key 的存在性
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return key;
    }

    private ApiKeyVO toVo(UserApiKey key, String plainKey) {
        ApiKeyVO vo = new ApiKeyVO();
        vo.setId(key.getId());
        vo.setProvider(key.getProvider());
        vo.setLabel(key.getLabel());
        vo.setMaskedKey(mask(plainKey));
        vo.setBaseUrl(key.getBaseUrl());
        vo.setModelName(catalogService.canonicalOrOriginal(key.getProvider(), key.getModelName()));
        vo.setIsDefault(key.getIsDefault() != null && key.getIsDefault() == 1);
        vo.setStatus(key.getStatus());
        vo.setLastTestAt(key.getLastTestAt());
        vo.setLastTestOk(key.getLastTestOk());
        vo.setCreatedAt(key.getCreatedAt());
        return vo;
    }

    /** 脱敏：sk-1***ab2c */
    static String mask(String key) {
        if (key == null || key.length() < 8) {
            return "***";
        }
        return key.substring(0, 3) + "***" + key.substring(key.length() - 4);
    }
}
