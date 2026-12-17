package com.csinterview.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.csinterview.common.pojo.user.dto.ApiKeySaveDTO;
import com.csinterview.common.pojo.user.dto.ApiKeyUpdateDTO;
import com.csinterview.common.pojo.user.entity.UserApiKey;
import com.csinterview.common.pojo.user.vo.ApiKeyVO;
import com.csinterview.user.client.AiServiceClient;
import com.csinterview.user.crypto.AesGcmCrypto;
import com.csinterview.user.mapper.UserApiKeyMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApiKeyServiceTest {

    private static final String SERVER_BASE_URL = "https://api.deepseek.com/v1";

    private UserApiKeyMapper keyMapper;
    private AesGcmCrypto crypto;
    private AiServiceClient aiServiceClient;
    private KeyUsageService keyUsageService;
    private LlmCatalogService catalogService;
    private ApiKeyService service;

    @BeforeEach
    void setUp() {
        keyMapper = mock(UserApiKeyMapper.class);
        crypto = mock(AesGcmCrypto.class);
        aiServiceClient = mock(AiServiceClient.class);
        keyUsageService = mock(KeyUsageService.class);
        catalogService = mock(LlmCatalogService.class);
        when(catalogService.supports("deepseek")).thenReturn(true);
        when(catalogService.baseUrlFor("deepseek")).thenReturn(SERVER_BASE_URL);
        service = new ApiKeyService(
                keyMapper, crypto, aiServiceClient, keyUsageService, catalogService);
    }

    @Test
    void createUsesServerBaseUrlAndKeepsUserModelName() {
        ApiKeySaveDTO dto = new ApiKeySaveDTO();
        dto.setProvider("deepseek");
        dto.setApiKey("sk-12345678");
        dto.setModelName("  Vendor/Custom-Model-2026  ");
        dto.setIsDefault(false);
        byte[] encrypted = new byte[]{1, 2, 3};
        when(crypto.encrypt(dto.getApiKey())).thenReturn(encrypted);
        when(keyMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        ApiKeyVO result = service.create(7L, dto);

        ArgumentCaptor<UserApiKey> captor = ArgumentCaptor.forClass(UserApiKey.class);
        verify(keyMapper).insert(captor.capture());
        UserApiKey saved = captor.getValue();
        assertEquals(SERVER_BASE_URL, saved.getBaseUrl());
        assertEquals("Vendor/Custom-Model-2026", saved.getModelName());
        assertEquals("Vendor/Custom-Model-2026", result.getModelName());
        assertEquals(SERVER_BASE_URL, result.getBaseUrl());
    }

    @Test
    void updateReplacesPreviouslyStoredBaseUrlWithCatalogValue() {
        UserApiKey existing = new UserApiKey();
        existing.setId(42L);
        existing.setUserId(7L);
        existing.setProvider("deepseek");
        existing.setBaseUrl("http://127.0.0.1:9999/private");
        existing.setModelName("old-model");
        byte[] encrypted = new byte[]{1, 2, 3};
        existing.setApiKeyCipher(encrypted);
        existing.setIsDefault(0);
        existing.setStatus(1);
        when(keyMapper.selectById(42L)).thenReturn(existing);
        when(crypto.decrypt(encrypted)).thenReturn("sk-12345678");

        ApiKeyUpdateDTO dto = new ApiKeyUpdateDTO();
        dto.setModelName("  Another/Exact-Model  ");

        ApiKeyVO result = service.update(7L, 42L, dto);

        verify(keyMapper).updateById(existing);
        assertEquals(SERVER_BASE_URL, existing.getBaseUrl());
        assertEquals("Another/Exact-Model", existing.getModelName());
        assertEquals(SERVER_BASE_URL, result.getBaseUrl());
        assertEquals("Another/Exact-Model", result.getModelName());
    }
}
