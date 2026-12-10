package com.csinterview.question.es;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.question.mapper.QuestionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 定时对账：以 MySQL（status=1）为准，
 * ① ES 缺失 → 补同步；② ES 多余（含下架题）→ 删除；③ updatedAt 变化 → 重新同步
 * 全量 diff（数据量 <10w 量级成本可忽略），保证最终一致
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(value = "question.es.reconcile-enabled", havingValue = "true", matchIfMissing = true)
public class EsReconcileTask {

    private final QuestionMapper questionMapper;
    private final QuestionEsService esService;
    private final QuestionSyncService syncService;

    @Value("${question.es.reconcile-interval-ms:300000}")
    private long reconcileIntervalMs;

    @Scheduled(fixedDelayString = "${question.es.reconcile-interval-ms:300000}", initialDelay = 90_000)
    public void reconcile() {
        try {
            esService.ensureIndex();

            Map<Long, Long> dbMap = questionMapper.selectList(new LambdaQueryWrapper<Question>()
                            .select(Question::getId, Question::getUpdatedAt)
                            .eq(Question::getStatus, 1))
                    .stream()
                    .collect(Collectors.toMap(Question::getId,
                            q -> QuestionSyncService.toMillis(q.getUpdatedAt())));
            Map<Long, Long> esMap = esService.fetchAllIdUpdatedAt();

            List<Long> toIndex = new ArrayList<>();
            dbMap.forEach((id, updatedAt) -> {
                if (!esMap.containsKey(id) || !esMap.get(id).equals(updatedAt)) {
                    toIndex.add(id);
                }
            });
            List<Long> toDelete = esMap.keySet().stream()
                    .filter(id -> !dbMap.containsKey(id))
                    .toList();

            if (toIndex.isEmpty() && toDelete.isEmpty()) {
                log.debug("[es-reconcile] 一致：MySQL {} / ES {}", dbMap.size(), esMap.size());
                return;
            }
            syncService.indexByIds(toIndex);
            esService.bulkDelete(toDelete);
            log.info("[es-reconcile] 修复完成：同步 {} 题，删除 {} 题（MySQL {} / ES {}）",
                    toIndex.size(), toDelete.size(), dbMap.size(), esMap.size());
        } catch (Exception e) {
            log.warn("[es-reconcile] 对账失败（下轮重试）: {}", e.getMessage());
        }
    }
}
