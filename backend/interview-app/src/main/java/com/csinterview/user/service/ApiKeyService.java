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
import com.csinterview.user.client.AiServiceClient;
import com.csinterview.user.crypto.AesGcmCrypto;
import com.csinterview.user.mapper.UserApiKeyMapper;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * BYOK Key 管理：CRUD、AES-GCM 加解密、脱敏、连通性测试与默认 Key 解析。
 */
@Slf4j
@Service
@AllArgsConstructor
public class ApiKeyService {

    private final UserApiKeyMapper keyMapper;
    private final AesGcmCrypto crypto;
    private final AiServiceClient aiServiceClient;
    private final KeyUsageService keyUsageService;
    private final LlmCatalogService catalogService;


    /** 查询用户全部 Key，密钥以密文解密后脱敏返回 */
    public List<ApiKeyVO> list(long userId) {
        List<UserApiKey> keys = keyMapper.selectList(Wrappers.<UserApiKey>lambdaQuery()
                .eq(UserApiKey::getUserId, userId)
                .orderByDesc(UserApiKey::getId));
        return keys.stream().map(k -> toVo(k, crypto.decrypt(k.getApiKeyCipher()))).toList();
    }

    /** 创建新 Key */
    @Transactional
    public ApiKeyVO create(long userId, ApiKeySaveDTO dto) {
        String provider = dto.getProvider();
        String baseUrl = requireBaseUrl(provider);
        String modelName = dto.getModelName() == null ? "" : dto.getModelName().trim();
        if (!StringUtils.hasText(modelName)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型名不能为空");
        }

        UserApiKey key = new UserApiKey();
        key.setUserId(userId);
        key.setProvider(provider);
        key.setLabel(StringUtils.hasText(dto.getLabel()) ? dto.getLabel() : provider);
        key.setApiKeyCipher(crypto.encrypt(dto.getApiKey()));
        key.setBaseUrl(baseUrl);
        key.setModelName(modelName);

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

    /** 更新 Key */
    @Transactional
    public ApiKeyVO update(long userId, long keyId, ApiKeyUpdateDTO dto) {
        UserApiKey key = requireOwned(userId, keyId);
        String provider = dto.getProvider() != null ? dto.getProvider() : key.getProvider();
        key.setProvider(provider);
        // Base URL 始终跟随服务端平台目录，不接受客户端传入的覆盖值。
        key.setBaseUrl(requireBaseUrl(provider));

        if (dto.getLabel() != null) {
            key.setLabel(dto.getLabel());
        }
        if (dto.getModelName() != null) {
            String modelName = dto.getModelName().trim();
            if (!StringUtils.hasText(modelName)) {
                throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型名不能为空");
            }
            key.setModelName(modelName);
        } else if (!StringUtils.hasText(key.getModelName())) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型名不能为空");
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

    /** 删除 Key */
    @Transactional
    public void delete(long userId, long keyId) {
        requireOwned(userId, keyId);
        keyMapper.deleteById(keyId);
        log.info("删除 API Key keyId={} userId={}", keyId, userId);
    }

    /** 测试 Key 连通性 */
    @Transactional
    public KeyTestResultVO test(long userId, long keyId) {
        UserApiKey key = requireOwned(userId, keyId);
        String plainKey = crypto.decrypt(key.getApiKeyCipher());
        KeyTestResultVO result = aiServiceClient.testKey(
                key.getProvider(), plainKey, requireBaseUrl(key.getProvider()), key.getModelName());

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
        log.info("API Key 连通性测试 keyId={} ok={} latency={}ms",
                keyId, ok, result.getLatencyMs());
        return result;
    }

    /** 解析用户默认可用 Key，供内部把请求交给 ai-service */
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
        vo.setBaseUrl(requireBaseUrl(key.getProvider()));
        vo.setModelName(key.getModelName());
        return vo;
    }

    /* ---------- 内部方法 ---------- */

    private String requireBaseUrl(String provider) {
        if (!catalogService.supports(provider)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "不支持的模型平台: " + provider);
        }
        String baseUrl = catalogService.baseUrlFor(provider);
        if (!StringUtils.hasText(baseUrl)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "模型平台缺少 Base URL: " + provider);
        }
        return baseUrl;
    }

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
        String currentBaseUrl = catalogService.baseUrlFor(key.getProvider());
        vo.setBaseUrl(currentBaseUrl != null ? currentBaseUrl : key.getBaseUrl());
        vo.setModelName(key.getModelName());
        vo.setIsDefault(key.getIsDefault() != null && key.getIsDefault() == 1);
        vo.setStatus(key.getStatus());
        vo.setLastTestAt(key.getLastTestAt());
        vo.setLastTestOk(key.getLastTestOk());
        vo.setCreatedAt(key.getCreatedAt());
        return vo;
    }

    static String mask(String key) {
        if (key == null || key.length() < 8) {
            return "***";
        }
        return key.substring(0, 3) + "***" + key.substring(key.length() - 4);
    }
}
