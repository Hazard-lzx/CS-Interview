package com.csinterview.question.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.plan.vo.KpNameVO;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.entity.QuestionKp;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.mapper.KnowledgePointMapper;
import com.csinterview.question.mapper.QuestionKpMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务间内部接口（M9，不经网关路由，X-Internal-Token 校验）。
 *
 * <p>plan 服务消费行为事件时补齐知识点名（仪表盘弱项/强项展示），
 * 以及按题目取知识点 id（judge.result → JUDGE 行为事件）。</p>
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalKpController {

    private final KnowledgePointMapper kpMapper;
    private final QuestionKpMapper questionKpMapper;

    @Value("${internal-token}")
    private String internalToken;

    /** 知识点名批量查询 */
    @GetMapping("/kps/batch")
    public R<List<KpNameVO>> batch(@RequestParam("ids") List<Long> ids,
                                   @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        if (ids == null || ids.isEmpty()) {
            return R.ok(List.of());
        }
        return R.ok(kpMapper.selectBatchIds(ids).stream().map(kp -> {
            KpNameVO vo = new KpNameVO();
            vo.setId(kp.getId());
            vo.setName(kp.getName());
            return vo;
        }).toList());
    }

    /** 题目关联知识点 id 列表 */
    @GetMapping("/questions/{id}/kp-ids")
    public R<List<Long>> kpIds(@PathVariable("id") Long questionId,
                               @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        return R.ok(questionKpMapper.selectList(new LambdaQueryWrapper<QuestionKp>()
                        .eq(QuestionKp::getQuestionId, questionId))
                .stream().map(QuestionKp::getKpId).toList());
    }
}
