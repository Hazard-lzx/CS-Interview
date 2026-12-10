package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.pojo.question.entity.QuestionTestCase;
import com.csinterview.common.pojo.question.vo.RandomQuestionVO;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.MasterySnapshotMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionTestCaseMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 组卷抽题（/random）：简历技能加权 + 弱项优先 + 随机补齐。
 *
 * 优先级：简历技能关联题（boostRatio，默认 0.4）→ 用户弱项题（weakRatio，默认 0.6，
 * 按剩余额度）→ 随机补齐。任一层无数据自动降级到下一层，调用方无需特殊处理。
 * ORDER BY RAND() 在数千行级题库上开销可接受（当前 700 行内）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionRandomService {

    /** 弱项知识点候选上限（按掌握度升序取 TopN） */
    private static final int WEAK_KP_LIMIT = 50;

    private final QuestionMapper questionMapper;
    private final QuestionKpMapper questionKpMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final QuestionTestCaseMapper questionTestCaseMapper;
    private final MasterySnapshotMapper masterySnapshotMapper;
    private final KnowledgePointService knowledgePointService;

    /**
     * @param type          1选择题 2简答(八股) 3算法编程
     * @param positionType  岗位方向，空则不限
     * @param count         抽题数
     * @param excludeIds    排除的题目 ID（逗号分隔，可空）
     * @param userId        用户 ID（启用弱项优先），可空
     * @param weakRatio     弱项题占比 0-1，默认 0.6（作用于技能加权后的剩余额度）
     * @param skills        简历技能名（逗号分隔，用于技能加权），可空
     * @param boostRatio    技能关联题占比 0-1，默认 0.4
     */
    public List<RandomQuestionVO> random(Integer type, String positionType, Integer difficulty, Long kpId,
                                         int count, String excludeIds, Long userId, Double weakRatio,
                                         String skills, Double boostRatio) {
        double weak = weakRatio == null ? 0.6 : Math.min(Math.max(weakRatio, 0), 1);
        double boost = boostRatio == null ? 0.4 : Math.min(Math.max(boostRatio, 0), 1);
        Set<Long> excluded = parseIds(excludeIds);
        // 父知识点展开为自身 + 全部后代
        List<Long> kpIds = knowledgePointService.selfAndDescendantIds(kpId);

        // 1. 简历技能加权：技能名 → 知识点（包含匹配）→ 关联题优先
        List<Question> picked = new ArrayList<>(pickBoost(type, positionType, difficulty, kpIds,
                (int) Math.ceil(count * boost), excluded, skills));
        // 2. 弱项优先（剩余额度按 weakRatio 比例）
        int remain = count - picked.size();
        int weakTarget = (userId == null || weak <= 0 || remain <= 0)
                ? 0 : (int) Math.ceil(remain * weak);
        if (weakTarget > 0) {
            List<Question> weakPicked = pickWeak(type, positionType, difficulty, kpIds,
                    weakTarget, excluded, userId);
            weakPicked = dedupe(weakPicked, picked);
            picked.addAll(weakPicked);
        }
        // 3. 随机补齐
        if (picked.size() < count) {
            picked.addAll(pickRandom(type, positionType, difficulty, kpIds,
                    count - picked.size(), excluded, picked));
        }
        return assemble(picked);
    }

    /** 简历技能加权：技能名包含匹配知识点（双向、忽略大小写），关联题随机抽取 */
    private List<Question> pickBoost(Integer type, String positionType, Integer difficulty, List<Long> kpIds,
                                     int boostTarget, Set<Long> excluded, String skills) {
        if (boostTarget <= 0 || skills == null || skills.isBlank()) {
            return List.of();
        }
        Set<String> skillNames = Arrays.stream(skills.split(","))
                .map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase()).collect(Collectors.toSet());
        if (skillNames.isEmpty()) {
            return List.of();
        }
        // 知识点树全量内存匹配（数百行级，开销可忽略）：kp 名包含技能或技能包含 kp 名
        List<KnowledgePoint> allKps = knowledgePointMapper.selectList(null);
        Set<Long> boostKpIds = allKps.stream()
                .filter(kp -> {
                    String name = kp.getName() == null ? "" : kp.getName().toLowerCase();
                    if (name.isEmpty()) {
                        return false;
                    }
                    return skillNames.stream().anyMatch(s -> name.contains(s) || s.contains(name));
                })
                .map(KnowledgePoint::getId).collect(Collectors.toSet());
        if (boostKpIds.isEmpty()) {
            log.debug("简历技能未匹配到知识点，组卷跳过技能加权: {}", skills);
            return List.of();
        }
        Set<Long> boostQuestionIds = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().in(QuestionKp::getKpId, boostKpIds))
                .stream().map(QuestionKp::getQuestionId).collect(Collectors.toSet());
        if (boostQuestionIds.isEmpty()) {
            return List.of();
        }
        QueryWrapper<Question> w = baseWrapper(type, positionType, difficulty, kpIds, excluded);
        w.in("id", boostQuestionIds).last("ORDER BY RAND() LIMIT " + boostTarget);
        return questionMapper.selectList(w);
    }

    /** 去重（弱项题可能已按技能加权抽中） */
    private List<Question> dedupe(List<Question> candidates, List<Question> picked) {
        Set<Long> pickedIds = picked.stream().map(Question::getId).collect(Collectors.toSet());
        return candidates.stream().filter(q -> !pickedIds.contains(q.getId())).toList();
    }

    /** 弱项优先：用户低掌握度知识点关联的题，随机取 weakTarget 道 */
    private List<Question> pickWeak(Integer type, String positionType, Integer difficulty, List<Long> kpIds,
                                    int weakTarget, Set<Long> excluded, Long userId) {
        if (weakTarget <= 0) {
            return List.of();
        }
        List<MasterySnapshot> snapshots = masterySnapshotMapper.selectList(
                new LambdaQueryWrapper<MasterySnapshot>()
                        .eq(MasterySnapshot::getUserId, userId)
                        .orderByAsc(MasterySnapshot::getMasteryScore)
                        .last("LIMIT " + WEAK_KP_LIMIT));
        if (snapshots.isEmpty()) {
            log.debug("用户 {} 无掌握度画像，组卷退化为全随机", userId);
            return List.of();
        }
        Set<Long> weakKpIds = snapshots.stream().map(MasterySnapshot::getKpId).collect(Collectors.toSet());
        // 弱项知识点关联的题目 ID
        Set<Long> weakQuestionIds = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().in(QuestionKp::getKpId, weakKpIds))
                .stream().map(QuestionKp::getQuestionId).collect(Collectors.toSet());
        if (weakQuestionIds.isEmpty()) {
            return List.of();
        }
        QueryWrapper<Question> w = baseWrapper(type, positionType, difficulty, kpIds, excluded);
        w.in("id", weakQuestionIds).last("ORDER BY RAND() LIMIT " + weakTarget);
        return questionMapper.selectList(w);
    }

    /** 随机补齐（排除已抽中与显式排除的题） */
    private List<Question> pickRandom(Integer type, String positionType, Integer difficulty, List<Long> kpIds,
                                      int remain, Set<Long> excluded, List<Question> picked) {
        if (remain <= 0) {
            return List.of();
        }
        QueryWrapper<Question> w = baseWrapper(type, positionType, difficulty, kpIds, excluded);
        if (!picked.isEmpty()) {
            w.notIn("id", picked.stream().map(Question::getId).toList());
        }
        w.last("ORDER BY RAND() LIMIT " + remain);
        return questionMapper.selectList(w);
    }

    private QueryWrapper<Question> baseWrapper(Integer type, String positionType, Integer difficulty,
                                               List<Long> kpIds, Set<Long> excluded) {
        // 算法题统一归属 common，抽算法题时不按岗位过滤
        boolean ignorePosition = type != null && type == 3;
        QueryWrapper<Question> w = new QueryWrapper<Question>()
                .eq("status", 1)
                .eq(type != null, "type", type)
                .eq(StringUtils.hasText(positionType) && !ignorePosition, "position_type", positionType)
                .eq(difficulty != null, "difficulty", difficulty);
        if (!kpIds.isEmpty()) {
            String in = kpIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            w.exists("SELECT 1 FROM question_kp qk WHERE qk.question_id = question.id AND qk.kp_id IN (" + in + ")");
        }
        if (!excluded.isEmpty()) {
            w.notIn("id", excluded);
        }
        return w;
    }

    /** 组装 VO：知识点名称、算法题 content/sampleCases/资源限制 */
    private List<RandomQuestionVO> assemble(List<Question> questions) {
        if (questions.isEmpty()) {
            return List.of();
        }
        List<Long> ids = questions.stream().map(Question::getId).toList();
        Map<Long, List<QuestionKp>> linksByQuestion = questionKpMapper.selectList(
                        new LambdaQueryWrapper<QuestionKp>().in(QuestionKp::getQuestionId, ids))
                .stream().collect(Collectors.groupingBy(QuestionKp::getQuestionId));

        Set<Long> kpIds = linksByQuestion.values().stream()
                .flatMap(List::stream).map(QuestionKp::getKpId).collect(Collectors.toSet());
        Map<Long, String> kpNames = kpIds.isEmpty() ? Map.of()
                : knowledgePointMapper.selectBatchIds(kpIds).stream()
                        .collect(Collectors.toMap(KnowledgePoint::getId, KnowledgePoint::getName));

        // 算法题示例用例（隐藏用例不下发）
        Map<Long, List<QuestionTestCase>> sampleByQuestion = questionTestCaseMapper.selectList(
                        new LambdaQueryWrapper<QuestionTestCase>()
                                .in(QuestionTestCase::getQuestionId, ids)
                                .eq(QuestionTestCase::getIsSample, 1)
                                .orderByAsc(QuestionTestCase::getSortOrder))
                .stream().collect(Collectors.groupingBy(QuestionTestCase::getQuestionId));

        return questions.stream().map(q -> {
            RandomQuestionVO vo = new RandomQuestionVO();
            vo.setQuestionId(q.getId());
            vo.setType(q.getType());
            vo.setTitle(q.getTitle());
            vo.setContent(q.getContent());
            vo.setDifficulty(q.getDifficulty());
            vo.setPositionType(q.getPositionType());
            List<QuestionKp> links = linksByQuestion.getOrDefault(q.getId(), List.of());
            LinkedHashSet<Long> orderedKpIds = links.stream()
                    .map(QuestionKp::getKpId).collect(Collectors.toCollection(LinkedHashSet::new));
            vo.setKpId(orderedKpIds.isEmpty() ? null : orderedKpIds.iterator().next());
            vo.setKpNames(orderedKpIds.stream().map(kpNames::get).filter(StringUtils::hasText).toList());
            vo.setLanguage(q.getLanguage());
            vo.setTimeLimitMs(q.getTimeLimitMs());
            vo.setMemoryLimitKb(q.getMemoryLimitKb());
            if (q.getType() != null && q.getType() == 3) {
                vo.setSampleCases(sampleByQuestion.getOrDefault(q.getId(), List.of()).stream()
                        .map(tc -> {
                            RandomQuestionVO.SampleCaseVO sc = new RandomQuestionVO.SampleCaseVO();
                            sc.setInput(tc.getCaseInput());
                            sc.setExpectedOutput(tc.getExpectedOutput());
                            return sc;
                        }).collect(Collectors.toList()));
            }
            return vo;
        }).collect(Collectors.toList());
    }

    private Set<Long> parseIds(String excludeIds) {
        if (!StringUtils.hasText(excludeIds)) {
            return Set.of();
        }
        try {
            return java.util.Arrays.stream(excludeIds.split(","))
                    .map(String::trim).filter(s -> !s.isEmpty())
                    .map(Long::parseLong).collect(Collectors.toSet());
        } catch (NumberFormatException e) {
            return Collections.emptySet();
        }
    }
}
