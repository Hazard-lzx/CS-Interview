package com.csinterview.user.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.csinterview.common.pojo.user.entity.KeyUsageStat;
import com.csinterview.common.pojo.user.entity.UserApiKey;
import com.csinterview.common.pojo.user.vo.KeyUsageVO;
import com.csinterview.user.mapper.KeyUsageStatMapper;
import com.csinterview.user.mapper.UserApiKeyMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Key 用量统计（日粒度累计与查询）
 */
@Service
public class KeyUsageService {

    private final KeyUsageStatMapper statMapper;
    private final UserApiKeyMapper keyMapper;

    public KeyUsageService(KeyUsageStatMapper statMapper, UserApiKeyMapper keyMapper) {
        this.statMapper = statMapper;
        this.keyMapper = keyMapper;
    }

    /**
     * 累加一次用量（连通测试成功 / ai-service 回传）
     */
    public void record(long userId, long keyId, int callCount, long tokenIn, long tokenOut) {
        KeyUsageStat stat = new KeyUsageStat();
        stat.setUserId(userId);
        stat.setKeyId(keyId);
        stat.setStatDate(LocalDate.now());
        stat.setCallCount(callCount);
        stat.setTokenIn(tokenIn);
        stat.setTokenOut(tokenOut);
        statMapper.upsertDaily(stat);
    }

    /**
     * ai-service 用量回传入口：keyId 为空时兜底记到该用户当前默认 Key
     */
    public void recordWithFallback(long userId, Long keyId, int callCount, long tokenIn, long tokenOut) {
        if (keyId == null) {
            UserApiKey key = keyMapper.selectOne(Wrappers.<UserApiKey>lambdaQuery()
                    .eq(UserApiKey::getUserId, userId)
                    .eq(UserApiKey::getIsDefault, 1)
                    .eq(UserApiKey::getStatus, 1)
                    .last("LIMIT 1"));
            if (key == null) {
                // Key 已被删除等极端场景：静默丢弃用量（统计用途，不值得报错重试）
                return;
            }
            keyId = key.getId();
        }
        record(userId, keyId, callCount, tokenIn, tokenOut);
    }

    /**
     * 查询最近 N 天用量：按日汇总 + 按 Key 汇总
     */
    public KeyUsageVO query(long userId, int days) {
        LocalDate start = LocalDate.now().minusDays(days - 1L);
        List<KeyUsageStat> stats = statMapper.selectList(Wrappers.<KeyUsageStat>lambdaQuery()
                .eq(KeyUsageStat::getUserId, userId)
                .ge(KeyUsageStat::getStatDate, start)
                .orderByAsc(KeyUsageStat::getStatDate));

        Map<LocalDate, KeyUsageVO.DailyUsage> dailyMap = new TreeMap<>();
        Map<Long, KeyUsageVO.KeySummary> keyMap = new HashMap<>();
        for (KeyUsageStat stat : stats) {
            accumulateDaily(dailyMap.computeIfAbsent(stat.getStatDate(), this::newDailyUsage), stat);
            accumulateSummary(keyMap.computeIfAbsent(stat.getKeyId(), this::newKeySummary), stat);
        }

        // Key 信息（provider/label）回填
        if (!keyMap.isEmpty()) {
            List<UserApiKey> keys = keyMapper.selectList(Wrappers.<UserApiKey>lambdaQuery()
                    .eq(UserApiKey::getUserId, userId)
                    .in(UserApiKey::getId, keyMap.keySet()));
            for (UserApiKey key : keys) {
                KeyUsageVO.KeySummary summary = keyMap.get(key.getId());
                summary.setProvider(key.getProvider());
                summary.setLabel(key.getLabel());
            }
        }

        KeyUsageVO vo = new KeyUsageVO();
        vo.setDaily(new ArrayList<>(dailyMap.values()));
        vo.setByKey(new ArrayList<>(keyMap.values()));
        return vo;
    }

    private KeyUsageVO.DailyUsage newDailyUsage(LocalDate date) {
        var usage = new KeyUsageVO.DailyUsage();
        usage.setStatDate(date);
        usage.setCallCount(0);
        usage.setTokenIn(0L);
        usage.setTokenOut(0L);
        return usage;
    }

    private KeyUsageVO.KeySummary newKeySummary(Long keyId) {
        var summary = new KeyUsageVO.KeySummary();
        summary.setKeyId(keyId);
        summary.setCallCount(0);
        summary.setTokenIn(0L);
        summary.setTokenOut(0L);
        return summary;
    }

    private void accumulateDaily(KeyUsageVO.DailyUsage usage, KeyUsageStat stat) {
        usage.setCallCount(usage.getCallCount() + stat.getCallCount());
        usage.setTokenIn(usage.getTokenIn() + stat.getTokenIn());
        usage.setTokenOut(usage.getTokenOut() + stat.getTokenOut());
    }

    private void accumulateSummary(KeyUsageVO.KeySummary summary, KeyUsageStat stat) {
        summary.setCallCount(summary.getCallCount() + stat.getCallCount());
        summary.setTokenIn(summary.getTokenIn() + stat.getTokenIn());
        summary.setTokenOut(summary.getTokenOut() + stat.getTokenOut());
    }
}
