package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuestionQueryDTO;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionCodeMeta;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.pojo.question.vo.CodeMetaVO;
import com.csinterview.common.pojo.question.vo.QuestionDetailVO;
import com.csinterview.common.pojo.question.vo.QuestionListVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.es.QuestionEsService;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.QuestionCodeMetaMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionOptionMapper;
import com.csinterview.question.mapper.QuestionTestCaseMapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.question.entity.QuestionOption;
import com.csinterview.common.pojo.question.entity.QuestionTestCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 题目检索：ES 主路径（组合过滤 + ik 全文），不可用时降级 MySQL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionQueryService {

    private final QuestionEsService esService;
    private final QuestionMapper questionMapper;
    private final QuestionKpMapper questionKpMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final QuestionOptionMapper questionOptionMapper;
    private final QuestionTestCaseMapper questionTestCaseMapper;
    private final QuestionCodeMetaMapper questionCodeMetaMapper;
    private final KnowledgePointService knowledgePointService;

    /** 题目公开详情：仅上架题；选择题不带 isCorrect，算法题只带示例用例 */
    public QuestionDetailVO detail(Long id) {
        Question q = questionMapper.selectById(id);
        if (q == null || q.getStatus() == null || q.getStatus() != 1) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在或已下架");
        }
        QuestionDetailVO vo = new QuestionDetailVO();
        vo.setId(q.getId());
        vo.setType(q.getType());
        vo.setTitle(q.getTitle());
        vo.setContent(q.getContent());
        vo.setDifficulty(q.getDifficulty());
        vo.setPositionType(q.getPositionType());
        vo.setLanguage(q.getLanguage());
        vo.setTimeLimitMs(q.getTimeLimitMs());
        vo.setMemoryLimitKb(q.getMemoryLimitKb());
        List<KnowledgePoint> kps = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().eq(QuestionKp::getQuestionId, id))
                .stream()
                .map(l -> knowledgePointMapper.selectById(l.getKpId()))
                .filter(kp -> kp != null)
                .toList();
        vo.setKpNames(kps.stream().map(KnowledgePoint::getName).toList());
        vo.setKpIds(kps.stream().map(KnowledgePoint::getId).toList());

        if (q.getType() == 1) {
            vo.setOptions(questionOptionMapper.selectList(
                            new LambdaQueryWrapper<QuestionOption>()
                                    .eq(QuestionOption::getQuestionId, id)
                                    .orderByAsc(QuestionOption::getSortOrder))
                    .stream().map(o -> {
                        QuestionDetailVO.OptionVO ov = new QuestionDetailVO.OptionVO();
                        ov.setOptionKey(o.getOptionKey());
                        ov.setContent(o.getContent());
                        return ov;
                    }).toList());
        }

        if (q.getType() == 3) {
            vo.setSampleCases(questionTestCaseMapper.selectList(
                            new LambdaQueryWrapper<QuestionTestCase>()
                                    .eq(QuestionTestCase::getQuestionId, id)
                                    .eq(QuestionTestCase::getIsSample, 1)
                                    .orderByAsc(QuestionTestCase::getSortOrder))
                    .stream().map(c -> {
                        QuestionDetailVO.SampleCaseVO sv = new QuestionDetailVO.SampleCaseVO();
                        sv.setInput(c.getCaseInput());
                        sv.setExpectedOutput(c.getExpectedOutput());
                        return sv;
                    }).toList());

            // LeetCode 风格判题元数据（前端取 starterCode 作编辑器默认骨架）；查询失败不阻断详情
            try {
                List<QuestionCodeMeta> metas = questionCodeMetaMapper.selectList(
                        new LambdaQueryWrapper<QuestionCodeMeta>().eq(QuestionCodeMeta::getQuestionId, id));
                if (!metas.isEmpty()) {
                    vo.setCodeMetas(metas.stream().collect(Collectors.toMap(
                            QuestionCodeMeta::getLanguage, m -> {
                                CodeMetaVO mv = new CodeMetaVO();
                                mv.setPreludeCode(m.getPreludeCode());
                                mv.setDriverCode(m.getDriverCode());
                                mv.setStarterCode(m.getStarterCode());
                                return mv;
                            })));
                }
            } catch (Exception e) {
                log.warn("题目 {} 判题元数据查询失败: {}", id, e.getMessage());
            }
        }
        return vo;
    }

    public PageResult<QuestionListVO> search(QuestionQueryDTO query) {
        // 选中父知识点时展开为自身 + 全部后代
        List<Long> kpIds = knowledgePointService.selfAndDescendantIds(query.getKpId());
        try {
            return esService.search(query, kpIds);
        } catch (Exception e) {
            log.warn("ES 检索不可用，降级 MySQL 查询: {}", e.getMessage());
            return mysqlSearch(query, kpIds);
        }
    }

    /** MySQL 降级：条件过滤 + LIKE 关键字（性能弱于 ES，仅作兜底） */
    private PageResult<QuestionListVO> mysqlSearch(QuestionQueryDTO q, List<Long> kpIds) {
        String keyword = StringUtils.hasText(q.getKeyword()) ? q.getKeyword().trim() : null;
        // 算法题统一归属 common，题型为算法时不受岗位筛选影响
        boolean ignorePosition = q.getType() != null && q.getType() == 3;

        QueryWrapper<Question> w = new QueryWrapper<Question>()
                .eq("status", 1)
                .eq(q.getType() != null, "type", q.getType())
                .eq(q.getDifficulty() != null, "difficulty", q.getDifficulty())
                .eq(StringUtils.hasText(q.getPositionType()) && !ignorePosition, "position_type", q.getPositionType())
                .orderByDesc("id");
        if (!kpIds.isEmpty()) {
            String in = kpIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            w.exists("SELECT 1 FROM question_kp qk WHERE qk.question_id = question.id AND qk.kp_id IN (" + in + ")");
        }
        if (keyword != null) {
            w.and(w2 -> w2.like("title", keyword).or().like("content", keyword));
        }

        long total = questionMapper.selectCount(w);
        if (total == 0) {
            return PageResult.empty();
        }
        w.last("LIMIT " + q.getOffset() + "," + q.getEffectivePageSize());
        List<Question> questions = questionMapper.selectList(w);
        return PageResult.of(total, assembleKpNames(questions));
    }

    private List<QuestionListVO> assembleKpNames(List<Question> questions) {
        List<Long> ids = questions.stream().map(Question::getId).toList();
        Map<Long, List<QuestionKp>> linksByQuestion = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().in(QuestionKp::getQuestionId, ids))
                .stream().collect(Collectors.groupingBy(QuestionKp::getQuestionId));

        Set<Long> kpIds = linksByQuestion.values().stream()
                .flatMap(List::stream).map(QuestionKp::getKpId).collect(Collectors.toSet());
        Map<Long, String> kpNames = kpIds.isEmpty() ? Map.of()
                : knowledgePointMapper.selectBatchIds(kpIds).stream()
                        .collect(Collectors.toMap(KnowledgePoint::getId, KnowledgePoint::getName));

        return questions.stream().map(q -> {
            QuestionListVO vo = new QuestionListVO();
            vo.setId(q.getId());
            vo.setType(q.getType());
            vo.setTitle(q.getTitle());
            vo.setDifficulty(q.getDifficulty());
            vo.setPositionType(q.getPositionType());
            vo.setStatus(q.getStatus());
            List<QuestionKp> links = linksByQuestion.getOrDefault(q.getId(), List.of()).stream()
                    .filter(l -> kpNames.containsKey(l.getKpId()))
                    .toList();
            vo.setKpIds(links.stream().map(QuestionKp::getKpId).toList());
            vo.setKpNames(links.stream().map(l -> kpNames.get(l.getKpId())).toList());
            return vo;
        }).toList();
    }
}
