package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.pojo.question.entity.WrongBook;
import com.csinterview.common.pojo.question.vo.WrongBookVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.WrongBookMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 错题本：答错自动收录（AI 弱点标签）、答对自动消灭、复习打卡流转
 */
@Service
@RequiredArgsConstructor
public class WrongBookService {

    private final WrongBookMapper wrongBookMapper;
    private final QuestionMapper questionMapper;
    private final QuestionKpMapper questionKpMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final KnowledgePointService knowledgePointService;

    /** 答错收录：首次插入 wrong_count=1，再次答错 wrong_count+1 并重新激活 */
    @Transactional
    public void upsertOnWrong(Long userId, Long questionId, List<String> errorTags) {
        WrongBook exist = wrongBookMapper.selectOne(new LambdaQueryWrapper<WrongBook>()
                .eq(WrongBook::getUserId, userId)
                .eq(WrongBook::getQuestionId, questionId));
        String tagStr = (errorTags == null || errorTags.isEmpty()) ? null : String.join(",", errorTags);
        if (exist == null) {
            WrongBook wb = new WrongBook();
            wb.setUserId(userId);
            wb.setQuestionId(questionId);
            wb.setWrongCount(1);
            wb.setErrorTags(tagStr);
            wb.setStatus(WrongBook.STATUS_PENDING);
            wb.setLastWrongAt(LocalDateTime.now());
            wrongBookMapper.insert(wb);
            return;
        }
        WrongBook up = new WrongBook();
        up.setId(exist.getId());
        up.setWrongCount(exist.getWrongCount() + 1);
        up.setStatus(WrongBook.STATUS_PENDING);
        up.setLastWrongAt(LocalDateTime.now());
        // AI 标签仅在本次评出时覆盖，避免旧标签被空值冲掉（如选择题无标签）
        if (tagStr != null) {
            up.setErrorTags(tagStr);
        }
        wrongBookMapper.updateById(up);
    }

    /** 答对自动消灭：待消灭 → 已掌握 */
    public void eliminateOnCorrect(Long userId, Long questionId) {
        wrongBookMapper.eliminateOnCorrect(userId, questionId);
    }

    /** 分页查询（status/errorTag/kpId/kpName 可选） */
    public PageResult<WrongBookVO> page(Long userId, Integer status, String errorTag, Long kpId, String kpName,
                                        PageParam pageParam) {
        // 父知识点展开为自身 + 全部后代
        List<Long> filterKpIds = knowledgePointService.selfAndDescendantIds(kpId);
        long total = wrongBookMapper.countPage(userId, status, errorTag, filterKpIds, kpName);
        if (total == 0) {
            return PageResult.empty();
        }
        List<WrongBook> rows = wrongBookMapper.selectPage(userId, status, errorTag, filterKpIds, kpName,
                pageParam.getOffset(), (int) pageParam.getEffectivePageSize());
        List<Long> questionIds = rows.stream().map(WrongBook::getQuestionId).distinct().toList();
        Map<Long, Question> questions = questionIds.stream()
                .collect(Collectors.toMap(id -> id, id -> questionMapper.selectById(id)));
        List<QuestionKp> links = questionIds.isEmpty() ? List.of()
                : questionKpMapper.selectList(new LambdaQueryWrapper<QuestionKp>()
                        .in(QuestionKp::getQuestionId, questionIds));
        Map<Long, List<QuestionKp>> linksByQuestion = links.stream()
                .collect(Collectors.groupingBy(QuestionKp::getQuestionId));
        List<Long> kpIds = links.stream().map(QuestionKp::getKpId).distinct().toList();
        Map<Long, KnowledgePoint> kps = kpIds.isEmpty() ? Map.of()
                : knowledgePointMapper.selectBatchIds(kpIds).stream()
                        .collect(Collectors.toMap(KnowledgePoint::getId, kp -> kp));
        return PageResult.of(total, rows.stream().map(wb -> {
            WrongBookVO vo = new WrongBookVO();
            vo.setId(wb.getId());
            vo.setQuestionId(wb.getQuestionId());
            Question q = questions.get(wb.getQuestionId());
            vo.setQuestionTitle(q == null ? "（原题已删除）" : q.getTitle());
            vo.setType(q == null ? null : q.getType());
            vo.setDifficulty(q == null ? null : q.getDifficulty());
            List<QuestionKp> rowLinks = linksByQuestion.getOrDefault(wb.getQuestionId(), List.of()).stream()
                    .filter(l -> kps.containsKey(l.getKpId()))
                    .toList();
            vo.setKpIds(rowLinks.stream().map(QuestionKp::getKpId).toList());
            vo.setKpNames(rowLinks.stream().map(l -> kps.get(l.getKpId()).getName()).toList());
            vo.setWrongCount(wb.getWrongCount());
            vo.setErrorTags(StringUtils.hasText(wb.getErrorTags())
                    ? Arrays.asList(wb.getErrorTags().split(",")) : List.of());
            vo.setStatus(wb.getStatus());
            vo.setLastWrongAt(wb.getLastWrongAt());
            vo.setCreatedAt(wb.getCreatedAt());
            return vo;
        }).toList());
    }

    /** 复习打卡：true 已掌握 / false 仍不会（wrong_count+1 重新待消灭） */
    public void review(Long userId, Long id, boolean result) {
        WrongBook wb = wrongBookMapper.selectById(id);
        if (wb == null || !wb.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "错题记录不存在");
        }
        WrongBook up = new WrongBook();
        up.setId(id);
        if (result) {
            up.setStatus(WrongBook.STATUS_MASTERED);
        } else {
            up.setWrongCount(wb.getWrongCount() + 1);
            up.setStatus(WrongBook.STATUS_PENDING);
            up.setLastWrongAt(LocalDateTime.now());
        }
        wrongBookMapper.updateById(up);
    }
}
