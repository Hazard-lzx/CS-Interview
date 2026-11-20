package com.csinterview.question.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionCodeMeta;
import com.csinterview.common.pojo.question.entity.QuestionTestCase;
import com.csinterview.common.pojo.question.vo.CodeMetaVO;
import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.mapper.QuestionCodeMetaMapper;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionTestCaseMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 服务间内部接口（M8，不经网关路由，X-Internal-Token 校验）。
 *
 * <p>judge 服务判题前拉取题目限制 + 全量测试用例（含隐藏用例，
 * 仅内网调用；隐藏用例内容绝不下发前端）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalJudgeController {

    private final QuestionMapper questionMapper;
    private final QuestionTestCaseMapper testCaseMapper;
    private final QuestionCodeMetaMapper codeMetaMapper;

    @Value("${internal-token}")
    private String internalToken;

    /** 判题用题数据：限制 + 用例（sort_order 升序）；非算法题/无题返回 40400 */
    @GetMapping("/questions/{id}/test-cases")
    public R<InternalQuestionCasesVO> testCases(@PathVariable("id") Long id,
                                                @RequestHeader(CommonConstants.HEADER_INTERNAL_TOKEN) String token) {
        if (!internalToken.equals(token)) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        Question question = questionMapper.selectById(id);
        if (question == null || question.getType() != 3) {
            throw new BizException(ErrorCode.NOT_FOUND, "算法题不存在");
        }
        List<QuestionTestCase> cases = testCaseMapper.selectList(
                new LambdaQueryWrapper<QuestionTestCase>()
                        .eq(QuestionTestCase::getQuestionId, id)
                        .orderByAsc(QuestionTestCase::getSortOrder));

        InternalQuestionCasesVO vo = new InternalQuestionCasesVO();
        vo.setTimeLimitMs(question.getTimeLimitMs());
        vo.setMemoryLimitKb(question.getMemoryLimitKb());
        vo.setLanguage(question.getLanguage());
        vo.setCases(cases.stream().map(c -> {
            InternalQuestionCasesVO.CaseVO cv = new InternalQuestionCasesVO.CaseVO();
            cv.setId(c.getId());
            cv.setCaseInput(c.getCaseInput());
            cv.setExpectedOutput(c.getExpectedOutput());
            cv.setIsSample(c.getIsSample());
            cv.setSortOrder(c.getSortOrder());
            return cv;
        }).toList());

        // LeetCode 风格判题元数据：查询失败降级为 null（走完整程序模式），不阻断判题
        try {
            List<QuestionCodeMeta> metas = codeMetaMapper.selectList(
                    new LambdaQueryWrapper<QuestionCodeMeta>().eq(QuestionCodeMeta::getQuestionId, id));
            if (!metas.isEmpty()) {
                vo.setCodeMeta(metas.stream().collect(Collectors.toMap(
                        QuestionCodeMeta::getLanguage, m -> {
                            CodeMetaVO mv = new CodeMetaVO();
                            mv.setPreludeCode(m.getPreludeCode());
                            mv.setDriverCode(m.getDriverCode());
                            mv.setStarterCode(m.getStarterCode());
                            return mv;
                        })));
            }
        } catch (Exception e) {
            log.warn("题目 {} 判题元数据查询失败，降级完整程序模式: {}", id, e.getMessage());
        }
        return R.ok(vo);
    }
}
