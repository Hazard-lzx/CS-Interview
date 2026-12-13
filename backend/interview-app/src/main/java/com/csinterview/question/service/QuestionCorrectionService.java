package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.CorrectionHandleDTO;
import com.csinterview.common.pojo.question.dto.QuestionCorrectionDTO;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionCorrection;
import com.csinterview.common.pojo.question.vo.QuestionCorrectionVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.question.mapper.QuestionCorrectionMapper;
import com.csinterview.question.mapper.QuestionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 题目纠错：用户提交 / 我的提交 / 管理端处理
 */
@Service
@RequiredArgsConstructor
public class QuestionCorrectionService {

    private final QuestionCorrectionMapper correctionMapper;
    private final QuestionMapper questionMapper;

    /** 用户提交纠错 */
    public Long submit(Long userId, Long questionId, QuestionCorrectionDTO dto) {
        Question q = questionMapper.selectById(questionId);
        if (q == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        QuestionCorrection c = new QuestionCorrection();
        c.setQuestionId(questionId);
        c.setUserId(userId);
        c.setContent(dto.getContent());
        c.setStatus(QuestionCorrection.STATUS_PENDING);
        correctionMapper.insert(c);
        return c.getId();
    }

    /** 我的纠错提交列表 */
    public PageResult<QuestionCorrectionVO> myList(Long userId, PageParam pageParam) {
        return pageQuery(new LambdaQueryWrapper<QuestionCorrection>()
                .eq(QuestionCorrection::getUserId, userId)
                .orderByDesc(QuestionCorrection::getId), pageParam);
    }

    /** 管理端：按状态分页查询（null=全部） */
    public PageResult<QuestionCorrectionVO> adminList(Integer status, PageParam pageParam) {
        return pageQuery(new LambdaQueryWrapper<QuestionCorrection>()
                .eq(status != null, QuestionCorrection::getStatus, status)
                .orderByAsc(QuestionCorrection::getStatus)
                .orderByDesc(QuestionCorrection::getId), pageParam);
    }

    /** 管理端：某题的纠错列表 */
    public PageResult<QuestionCorrectionVO> adminListByQuestion(Long questionId, Integer status,
                                                                PageParam pageParam) {
        return pageQuery(new LambdaQueryWrapper<QuestionCorrection>()
                .eq(QuestionCorrection::getQuestionId, questionId)
                .eq(status != null, QuestionCorrection::getStatus, status)
                .orderByAsc(QuestionCorrection::getStatus)
                .orderByDesc(QuestionCorrection::getId), pageParam);
    }

    /** 管理端处理：采纳（1）/驳回（2） */
    public void handle(Long correctionId, Long handlerId, CorrectionHandleDTO dto) {
        QuestionCorrection c = correctionMapper.selectById(correctionId);
        if (c == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "纠错记录不存在");
        }
        if (c.getStatus() != QuestionCorrection.STATUS_PENDING) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该纠错已处理");
        }
        QuestionCorrection up = new QuestionCorrection();
        up.setId(correctionId);
        up.setStatus(dto.getStatus());
        up.setHandlerId(handlerId);
        up.setHandleNote(dto.getHandleNote());
        correctionMapper.updateById(up);
        // 采纳后的题目修正由管理员通过 PUT /api/admin/questions/{id} 落地
    }

    private PageResult<QuestionCorrectionVO> pageQuery(LambdaQueryWrapper<QuestionCorrection> w,
                                                       PageParam pageParam) {
        long total = correctionMapper.selectCount(w);
        if (total == 0) {
            return PageResult.empty();
        }
        w.last("LIMIT " + pageParam.getOffset() + "," + pageParam.getEffectivePageSize());
        List<QuestionCorrection> rows = correctionMapper.selectList(w);

        Map<Long, String> titles = rows.stream()
                .map(QuestionCorrection::getQuestionId).distinct().toList()
                .stream()
                .collect(Collectors.toMap(id -> id, id -> {
                    Question q = questionMapper.selectById(id);
                    return q == null ? "（原题已删除）" : q.getTitle();
                }));
        return PageResult.of(total, rows.stream().map(c -> {
            QuestionCorrectionVO vo = new QuestionCorrectionVO();
            vo.setId(c.getId());
            vo.setQuestionId(c.getQuestionId());
            vo.setQuestionTitle(titles.get(c.getQuestionId()));
            vo.setUserId(c.getUserId());
            vo.setContent(c.getContent());
            vo.setStatus(c.getStatus());
            vo.setHandlerId(c.getHandlerId());
            vo.setHandleNote(c.getHandleNote());
            vo.setCreatedAt(c.getCreatedAt());
            vo.setUpdatedAt(c.getUpdatedAt());
            return vo;
        }).toList());
    }
}
