package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuestionAdminDTO;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.pojo.question.entity.QuestionOption;
import com.csinterview.common.pojo.question.vo.QuestionAdminVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.es.QuestionSyncService;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionOptionMapper;
import com.csinterview.question.mapper.QuizRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 管理端题目维护：创建 / 更新（纠错落地）/ 上架下架 / 删除
 * 所有变更双写 ES（同步失败不阻断主流程，由对账任务兜底）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionAdminService {

    private final QuestionMapper questionMapper;
    private final QuestionOptionMapper questionOptionMapper;
    private final QuestionKpMapper questionKpMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final QuizRecordMapper quizRecordMapper;
    private final QuestionSyncService syncService;

    /** 管理端分页查询（含下架题；按岗位/类型/难度/状态过滤） */
    public PageResult<QuestionAdminVO> adminList(Long id, String positionType, Integer type,
                                                 Integer difficulty, Integer status,
                                                 PageParam pageParam) {
        LambdaQueryWrapper<Question> w = new LambdaQueryWrapper<Question>()
                .eq(id != null, Question::getId, id)
                .eq(StringUtils.hasText(positionType), Question::getPositionType, positionType)
                .eq(type != null, Question::getType, type)
                .eq(difficulty != null, Question::getDifficulty, difficulty)
                .eq(status != null, Question::getStatus, status)
                .orderByDesc(Question::getId);
        long total = questionMapper.selectCount(w);
        if (total == 0) {
            return PageResult.empty();
        }
        w.last("LIMIT " + pageParam.getOffset() + "," + pageParam.getEffectivePageSize());
        List<Question> questions = questionMapper.selectList(w);
        return PageResult.of(total, questions.stream().map(q -> assembleVO(q, false)).toList());
    }

    public QuestionAdminVO getDetail(Long id) {
        Question q = questionMapper.selectById(id);
        if (q == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        return assembleVO(q, true);
    }

    @Transactional
    public Long create(QuestionAdminDTO dto) {
        validate(dto);
        Question q = new Question();
        applyDTO(q, dto);
        q.setSource("admin");
        questionMapper.insert(q);

        saveOptions(q.getId(), dto);
        saveKps(q.getId(), dto.getKpIds());
        syncQuietly(q.getId());
        return q.getId();
    }

    /** 更新（纠错采纳后的修正落地也走这里） */
    @Transactional
    public void update(Long id, QuestionAdminDTO dto) {
        Question exist = questionMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        validate(dto);
        Question q = new Question();
        applyDTO(q, dto);
        q.setId(id);
        questionMapper.updateById(q);

        // 选项与知识点全量重写
        questionOptionMapper.delete(new LambdaQueryWrapper<QuestionOption>()
                .eq(QuestionOption::getQuestionId, id));
        saveOptions(id, dto);
        questionKpMapper.delete(new LambdaQueryWrapper<QuestionKp>()
                .eq(QuestionKp::getQuestionId, id));
        saveKps(id, dto.getKpIds());
        syncQuietly(id);
    }

    /** 上架/下架 */
    @Transactional
    public void changeStatus(Long id, boolean online) {
        Question q = questionMapper.selectById(id);
        if (q == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        Question up = new Question();
        up.setId(id);
        up.setStatus(online ? 1 : 0);
        questionMapper.updateById(up);
        syncQuietly(id);
    }

    /** 删除：有刷题记录的题不允许物理删除，强制下架保护 */
    @Transactional
    public void delete(Long id) {
        Question q = questionMapper.selectById(id);
        if (q == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        if (quizRecordMapper.countByQuestionId(id) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "该题已有刷题记录，不可删除；请改为下架");
        }
        questionKpMapper.delete(new LambdaQueryWrapper<QuestionKp>()
                .eq(QuestionKp::getQuestionId, id));
        questionOptionMapper.delete(new LambdaQueryWrapper<QuestionOption>()
                .eq(QuestionOption::getQuestionId, id));
        questionMapper.deleteById(id);
        try {
            syncService.deleteQuestion(id);
        } catch (Exception e) {
            log.warn("ES 删除题目 {} 失败（对账兜底）: {}", id, e.getMessage());
        }
    }

    private void validate(QuestionAdminDTO dto) {
        if (dto.getType() != 1 && dto.getType() != 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, "题型仅支持 1选择 2简答");
        }
        if (dto.getDifficulty() == null || dto.getDifficulty() < 1 || dto.getDifficulty() > 3) {
            throw new BizException(ErrorCode.BAD_REQUEST, "难度为 1/2/3");
        }
        if (dto.getType() == 1) {
            if (dto.getOptions() == null || dto.getOptions().size() != 4) {
                throw new BizException(ErrorCode.BAD_REQUEST, "选择题必须提供 4 个选项");
            }
            String answer = dto.getAnswer();
            if (answer == null || answer.length() != 1 || answer.charAt(0) < 'A' || answer.charAt(0) > 'D') {
                throw new BizException(ErrorCode.BAD_REQUEST, "选择题答案须为 A-D");
            }
            long correctCount = dto.getOptions().stream()
                    .filter(o -> o.getIsCorrect() != null && o.getIsCorrect() == 1).count();
            String correctKey = dto.getOptions().stream()
                    .filter(o -> o.getIsCorrect() != null && o.getIsCorrect() == 1)
                    .map(QuestionAdminDTO.OptionItem::getOptionKey).findFirst().orElse(null);
            if (correctCount != 1 || !dto.getAnswer().equals(correctKey)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "有且仅有一个正确选项且须与 answer 一致");
            }
        }
    }

    private void applyDTO(Question q, QuestionAdminDTO dto) {
        q.setType(dto.getType());
        q.setTitle(dto.getTitle());
        q.setContent(dto.getContent());
        q.setAnswer(dto.getAnswer());
        q.setAnalysis(dto.getAnalysis());
        q.setDifficulty(dto.getDifficulty());
        q.setPositionType(dto.getPositionType());
        q.setStatus(dto.getStatus() == null ? 1 : dto.getStatus());
    }

    private void saveOptions(Long questionId, QuestionAdminDTO dto) {
        if (dto.getType() != 1 || dto.getOptions() == null) {
            return;
        }
        int sort = 1;
        for (QuestionAdminDTO.OptionItem opt : dto.getOptions()) {
            QuestionOption po = new QuestionOption();
            po.setQuestionId(questionId);
            po.setOptionKey(opt.getOptionKey());
            po.setContent(opt.getContent());
            po.setIsCorrect(opt.getIsCorrect() == null ? 0 : opt.getIsCorrect());
            po.setSortOrder(sort++);
            questionOptionMapper.insert(po);
        }
    }

    private void saveKps(Long questionId, List<Long> kpIds) {
        if (kpIds == null || kpIds.isEmpty()) {
            return;
        }
        List<KnowledgePoint> kps = knowledgePointMapper.selectBatchIds(kpIds);
        if (kps.size() != kpIds.size()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "存在无效的知识点 id");
        }
        for (Long kpId : kpIds) {
            QuestionKp link = new QuestionKp();
            link.setQuestionId(questionId);
            link.setKpId(kpId);
            questionKpMapper.insert(link);
        }
    }

    private QuestionAdminVO assembleVO(Question q, boolean withDetail) {
        QuestionAdminVO vo = new QuestionAdminVO();
        vo.setId(q.getId());
        vo.setType(q.getType());
        vo.setTitle(q.getTitle());
        vo.setAnswer(q.getAnswer());
        vo.setAnalysis(q.getAnalysis());
        vo.setDifficulty(q.getDifficulty());
        vo.setPositionType(q.getPositionType());
        vo.setStatus(q.getStatus());
        vo.setSource(q.getSource());
        vo.setUpdatedAt(q.getUpdatedAt());
        vo.setContent(q.getContent());

        if (withDetail && q.getType() == 1) {
            List<QuestionOption> options = questionOptionMapper.selectList(
                    new LambdaQueryWrapper<QuestionOption>()
                            .eq(QuestionOption::getQuestionId, q.getId())
                            .orderByAsc(QuestionOption::getSortOrder));
            vo.setOptions(options.stream().map(o -> {
                QuestionAdminVO.OptionVO ov = new QuestionAdminVO.OptionVO();
                ov.setOptionKey(o.getOptionKey());
                ov.setContent(o.getContent());
                ov.setIsCorrect(o.getIsCorrect());
                return ov;
            }).toList());
        }

        List<QuestionKp> links = questionKpMapper.selectList(
                new LambdaQueryWrapper<QuestionKp>().eq(QuestionKp::getQuestionId, q.getId()));
        if (!links.isEmpty()) {
            Set<Long> kpIds = links.stream().map(QuestionKp::getKpId).collect(Collectors.toSet());
            Map<Long, String> names = knowledgePointMapper.selectBatchIds(kpIds).stream()
                    .collect(Collectors.toMap(KnowledgePoint::getId, KnowledgePoint::getName));
            vo.setKps(links.stream().map(l -> {
                QuestionAdminVO.KpVO kv = new QuestionAdminVO.KpVO();
                kv.setId(l.getKpId());
                kv.setName(names.get(l.getKpId()));
                return kv;
            }).toList());
        }
        return vo;
    }

    /** ES 双写：失败仅告警，不阻断 MySQL 主流程（对账任务最终一致） */
    private void syncQuietly(Long questionId) {
        try {
            syncService.indexQuestion(questionId);
        } catch (Exception e) {
            log.warn("ES 同步题目 {} 失败（对账兜底）: {}", questionId, e.getMessage());
        }
    }
}
