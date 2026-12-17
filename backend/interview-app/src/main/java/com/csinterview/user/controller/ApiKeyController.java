package com.csinterview.user.controller;

import com.csinterview.common.pojo.user.dto.ApiKeySaveDTO;
import com.csinterview.common.pojo.user.dto.ApiKeyUpdateDTO;
import com.csinterview.common.pojo.user.vo.ApiKeyVO;
import com.csinterview.common.pojo.user.vo.KeyTestResultVO;
import com.csinterview.common.pojo.user.vo.KeyUsageVO;
import com.csinterview.common.pojo.user.vo.LlmCatalogVO;
import com.csinterview.common.result.R;
import com.csinterview.user.service.LlmCatalogService;
import com.csinterview.user.service.ApiKeyService;
import com.csinterview.user.service.KeyUsageService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * BYOK Key 管理
 */
@Validated
@RestController
@RequestMapping("/api/keys")
@RequiredArgsConstructor
public class ApiKeyController {

    private final ApiKeyService apiKeyService;
    private final KeyUsageService keyUsageService;
    private final LlmCatalogService catalogService;
    private final CurrentUser currentUser;

    /** 平台目录：平台名称与对应 Base URL */
    @GetMapping("/catalog")
    public R<LlmCatalogVO> catalog() {
        return R.ok(catalogService.getCatalog());
    }

    /** 查询用户所有 Key 列表*/
    @GetMapping
    public R<List<ApiKeyVO>> list() {
        return R.ok(apiKeyService.list(currentUser.userId()));
    }

    /** 创建新 Key */
    @PostMapping
    public R<ApiKeyVO> create(@Valid @RequestBody ApiKeySaveDTO dto) {
        return R.ok(apiKeyService.create(currentUser.userId(), dto));
    }

    /** 更新 Key */
    @PutMapping("/{id}")
    public R<ApiKeyVO> update(@PathVariable Long id, @Valid @RequestBody ApiKeyUpdateDTO dto) {
        return R.ok(apiKeyService.update(currentUser.userId(), id, dto));
    }

    /** 删除 Key */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        apiKeyService.delete(currentUser.userId(), id);
        return R.ok();
    }

    /** 连通性测试：ai-service 用该 Key 发一次最小补全 */
    @PostMapping("/{id}/test")
    public R<KeyTestResultVO> test(@PathVariable Long id) {
        return R.ok(apiKeyService.test(currentUser.userId(), id));
    }

    /** 用量统计（日粒度） */
    @GetMapping("/usage")
    public R<KeyUsageVO> usage(@RequestParam(defaultValue = "30") @Min(1) @Max(90) int days) {
        return R.ok(keyUsageService.query(currentUser.userId(), days));
    }
}
