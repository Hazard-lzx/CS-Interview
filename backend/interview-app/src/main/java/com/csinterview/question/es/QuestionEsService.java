package com.csinterview.question.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.CountResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuestionQueryDTO;
import com.csinterview.common.pojo.question.vo.QuestionListVO;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ES 访问层：索引管理、批量写、检索、对账数据拉取
 */
@Service
@RequiredArgsConstructor
public class QuestionEsService {

    public static final String INDEX = "question";
    private static final int SCROLL_BATCH = 1000;

    private final ElasticsearchClient client;

    /** 确保索引存在（不存在则按 classpath mapping 创建，幂等） */
    @SneakyThrows(IOException.class)
    public void ensureIndex() {
        boolean exists = client.indices().exists(e -> e.index(INDEX)).value();
        if (exists) {
            return;
        }
        try (Reader reader = new InputStreamReader(
                new ClassPathResource("es/question-index.json").getInputStream(), StandardCharsets.UTF_8)) {
            client.indices().create(c -> c.index(INDEX).withJson(reader));
        }
    }

    /** 索引文档总数（对账快路径） */
    @SneakyThrows(IOException.class)
    public long count() {
        return client.count(c -> c.index(INDEX)).count();
    }

    /** 批量 upsert（按文档 id 幂等覆盖） */
    public void bulkIndex(List<QuestionEsDoc> docs) throws IOException {
        if (docs.isEmpty()) {
            return;
        }
        BulkRequest.Builder br = new BulkRequest.Builder();
        for (QuestionEsDoc doc : docs) {
            br.operations(op -> op.index(idx -> idx
                    .index(INDEX).id(String.valueOf(doc.id())).document(doc)));
        }
        BulkResponse resp = client.bulk(br.build());
        if (resp.errors()) {
            throw new IOException("bulk index 部分失败，首条错误: " + firstError(resp));
        }
    }

    /** 批量删除（文档不存在视为成功） */
    public void bulkDelete(List<Long> ids) throws IOException {
        if (ids.isEmpty()) {
            return;
        }
        BulkRequest.Builder br = new BulkRequest.Builder();
        for (Long id : ids) {
            br.operations(op -> op.delete(d -> d.index(INDEX).id(String.valueOf(id))));
        }
        BulkResponse resp = client.bulk(br.build());
        if (resp.errors()) {
            String err = firstError(resp);
            if (err != null && !err.contains("document_missing_exception")) {
                throw new IOException("bulk delete 部分失败: " + err);
            }
        }
    }

    /**
     * 组合检索：status=1 基线 + type/difficulty/positionType/kpId 精确过滤 + keyword 全文（title 加权）
     */
    @SneakyThrows(IOException.class)
    public PageResult<QuestionListVO> search(QuestionQueryDTO q, List<Long> kpIds) {
        boolean hasKeyword = StringUtils.hasText(q.getKeyword());
        // 算法题统一归属 common，题型为算法时不受岗位筛选影响，保证各岗位下都能完整看到算法题
        boolean ignorePosition = q.getType() != null && q.getType() == 3;
        SearchResponse<QuestionEsDoc> resp = client.search(s -> {
            s.index(INDEX)
                    .query(bq -> bq.bool(bool -> {
                        bool.filter(f -> f.term(t -> t.field("status").value("1")));
                        if (q.getType() != null) {
                            bool.filter(f -> f.term(t -> t.field("type").value(String.valueOf(q.getType()))));
                        }
                        if (q.getDifficulty() != null) {
                            bool.filter(f -> f.term(t -> t.field("difficulty").value(String.valueOf(q.getDifficulty()))));
                        }
                        if (StringUtils.hasText(q.getPositionType()) && !ignorePosition) {
                            bool.filter(f -> f.term(t -> t.field("positionType").value(q.getPositionType())));
                        }
                        if (!kpIds.isEmpty()) {
                            // 父知识点已展开为自身 + 后代，用 terms 一次匹配
                            List<FieldValue> values = kpIds.stream()
                                    .map(id -> FieldValue.of(String.valueOf(id)))
                                    .toList();
                            bool.filter(f -> f.terms(t -> t.field("kpIds").terms(v -> v.value(values))));
                        }
                        if (hasKeyword) {
                            bool.must(m -> m.multiMatch(mm -> mm
                                    .fields("title^3", "content", "kpNames")
                                    .query(q.getKeyword())));
                        }
                        return bool;
                    }))
                    .trackTotalHits(t -> t.enabled(true));
            if (hasKeyword) {
                s.sort(so -> so.score(sc -> sc.order(SortOrder.Desc)));
            }
            s.sort(so -> so.field(f -> f.field("id").order(SortOrder.Asc)))
                    .from((int) q.getOffset())
                    .size((int) q.getEffectivePageSize());
            return s;
        }, QuestionEsDoc.class);

        List<QuestionListVO> records = resp.hits().hits().stream()
                .map(Hit::source)
                .map(this::toVO)
                .toList();
        long total = resp.hits().total() == null ? records.size() : resp.hits().total().value();
        return PageResult.of(total, records);
    }

    /** 对账数据：全量 (id -> updatedAt 毫秒)，search_after 游标分页 + source 过滤只取 updatedAt */
    @SneakyThrows(IOException.class)
    public Map<Long, Long> fetchAllIdUpdatedAt() {
        Map<Long, Long> result = new HashMap<>();
        List<FieldValue> searchAfter = null;
        while (true) {
            final List<FieldValue> after = searchAfter;
            SearchResponse<UpdatedAtOnly> resp = client.search(s -> {
                s.index(INDEX).size(SCROLL_BATCH)
                        .source(src -> src.filter(f -> f.includes("updatedAt")))
                        .sort(so -> so.field(f -> f.field("id").order(SortOrder.Asc)));
                if (after != null) {
                    s.searchAfter(after);
                }
                return s;
            }, UpdatedAtOnly.class);

            List<Hit<UpdatedAtOnly>> hits = resp.hits().hits();
            if (hits.isEmpty()) {
                break;
            }
            for (Hit<UpdatedAtOnly> hit : hits) {
                UpdatedAtOnly src = hit.source();
                long updatedAt = (src == null || src.updatedAt() == null) ? 0L : src.updatedAt();
                result.put(Long.parseLong(hit.id()), updatedAt);
            }
            searchAfter = hits.get(hits.size() - 1).sort();
            if (hits.size() < SCROLL_BATCH) {
                break;
            }
        }
        return result;
    }

    /** source 过滤后的最小投影（对账专用） */
    public record UpdatedAtOnly(Long updatedAt) {
    }

    private QuestionListVO toVO(QuestionEsDoc doc) {
        QuestionListVO vo = new QuestionListVO();
        vo.setId(doc.id());
        vo.setType(Integer.valueOf(doc.type()));
        vo.setTitle(doc.title());
        vo.setDifficulty(Integer.valueOf(doc.difficulty()));
        vo.setPositionType(doc.positionType());
        vo.setStatus(Integer.valueOf(doc.status()));
        vo.setKpNames(doc.kpNames() == null ? List.of() : doc.kpNames());
        vo.setKpIds(doc.kpIds() == null ? List.of()
                : doc.kpIds().stream().filter(StringUtils::hasText).map(Long::valueOf).toList());
        return vo;
    }

    private String firstError(BulkResponse resp) {
        return resp.items().stream()
                .filter(i -> i.error() != null)
                .map(i -> String.valueOf(i.error().type()))
                .findFirst()
                .orElse(null);
    }
}
