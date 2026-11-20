package com.csinterview.question.es;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.csinterview.question.mapper.QuestionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * MySQL → ES 同步：全量重建 / 单题双写（CRUD 调用）/ 启动初始化
 * 同步范围仅 status=1（上架）题目；下架即从 ES 删除
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionSyncService implements ApplicationRunner {

    private static final int BATCH_SIZE = 500;

    private final QuestionMapper questionMapper;
    private final QuestionKpMapper questionKpMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final QuestionEsService esService;

    @Value("${question.es.init-sync-enabled:true}")
    private boolean initSyncEnabled;

    /** 启动初始化：确保索引存在；索引为空且 MySQL 有数据时全量同步 */
    @Override
    public void run(ApplicationArguments args) {
        if (!initSyncEnabled) {
            return;
        }
        try {
            esService.ensureIndex();
            long dbCount = questionMapper.selectCount(
                    new LambdaQueryWrapper<Question>().eq(Question::getStatus, 1));
            long esCount = esService.count();
            if (dbCount > 0 && esCount == 0) {
                int synced = fullSync();
                log.info("[es-init] 索引为空，已全量同步 {} 题（MySQL 上架 {} 题）", synced, dbCount);
            } else {
                log.info("[es-init] 索引就绪：ES {} / MySQL 上架 {}，后续由对账任务保障一致", esCount, dbCount);
            }
        } catch (Exception e) {
            log.warn("[es-init] ES 初始化失败（检索将降级 MySQL，对账任务稍后自动重试）: {}", e.getMessage());
        }
    }

    /** 全量同步：MySQL（status=1）按 id 分页覆盖写 ES，不清理 ES 多余文档（由对账负责） */
    public int fullSync() throws Exception {
        int synced = 0;
        long lastId = 0L;
        while (true) {
            List<Question> batch = questionMapper.selectList(new LambdaQueryWrapper<Question>()
                    .eq(Question::getStatus, 1)
                    .gt(Question::getId, lastId)
                    .orderByAsc(Question::getId)
                    .last("LIMIT " + BATCH_SIZE));
            if (batch.isEmpty()) {
                break;
            }
            esService.bulkIndex(buildDocs(batch));
            lastId = batch.get(batch.size() - 1).getId();
            synced += batch.size();
        }
        return synced;
    }

    /** 单题双写入口：上架则 upsert，下架/不存在则删除（供题目 CRUD 调用） */
    public void indexQuestion(Long questionId) throws Exception {
        Question q = questionMapper.selectById(questionId);
        if (q == null || q.getStatus() == null || q.getStatus() != 1) {
            esService.bulkDelete(List.of(questionId));
            return;
        }
        esService.bulkIndex(buildDocs(List.of(q)));
    }

    /** 单题删除入口（供题目删除/下架调用） */
    public void deleteQuestion(Long questionId) throws Exception {
        esService.bulkDelete(List.of(questionId));
    }

    /** 按 id 集合同步（对账任务调用） */
    public void indexByIds(Collection<Long> ids) throws Exception {
        for (Long id : ids) {
            indexQuestion(id);
        }
    }

    private List<QuestionEsDoc> buildDocs(List<Question> questions) {
        List<Long> questionIds = questions.stream().map(Question::getId).toList();
        Map<Long, List<QuestionKp>> linksByQuestion = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().in(QuestionKp::getQuestionId, questionIds))
                .stream().collect(Collectors.groupingBy(QuestionKp::getQuestionId));

        Set<Long> kpIds = linksByQuestion.values().stream()
                .flatMap(List::stream).map(QuestionKp::getKpId).collect(Collectors.toSet());
        Map<Long, String> kpNames = kpIds.isEmpty() ? Map.of()
                : knowledgePointMapper.selectBatchIds(kpIds).stream()
                        .collect(Collectors.toMap(KnowledgePoint::getId, KnowledgePoint::getName));

        return questions.stream().map(q -> {
            List<QuestionKp> links = linksByQuestion.getOrDefault(q.getId(), List.of());
            return new QuestionEsDoc(
                    q.getId(),
                    q.getTitle(),
                    q.getContent(),
                    String.valueOf(q.getType()),
                    String.valueOf(q.getDifficulty()),
                    q.getPositionType(),
                    links.stream().map(l -> kpNames.get(l.getKpId())).collect(Collectors.toList()),
                    links.stream().map(l -> String.valueOf(l.getKpId())).collect(Collectors.toList()),
                    String.valueOf(q.getStatus()),
                    toMillis(q.getUpdatedAt()));
        }).toList();
    }

    static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
