package com.csinterview.judge.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.judge.dto.JudgeSubmitDTO;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.judge.service.JudgeSubmitService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 判题 API（提交 / 轮询 / 分页）
 */
@RestController
@RequestMapping("/api/judge/submissions")
@RequiredArgsConstructor
public class JudgeController {

    private final JudgeSubmitService submitService;

    /** 提交判题：排队即返回（前端 2s 轮询 GET /{submissionNo}） */
    @PostMapping
    public R<JudgeResultVO> submit(@Valid @RequestBody JudgeSubmitDTO dto,
                                   @RequestHeader(value = CommonConstants.HEADER_USER_ID, required = false) Long userId) {
        requireLogin(userId);
        return R.ok(submitService.submit(userId, dto));
    }

    /** 查询判题结果 */
    @GetMapping("/{submissionNo}")
    public R<JudgeResultVO> get(@PathVariable("submissionNo") String submissionNo,
                                @RequestHeader(value = CommonConstants.HEADER_USER_ID, required = false) Long userId) {
        requireLogin(userId);
        return R.ok(submitService.getByNo(userId, submissionNo));
    }

    /** 我的提交记录分页 ?questionId=&sessionId= */
    @GetMapping
    public R<PageResult<JudgeResultVO>> list(@RequestHeader(value = CommonConstants.HEADER_USER_ID, required = false) Long userId,
                                             @RequestParam(required = false) Long questionId,
                                             @RequestParam(required = false) Long sessionId,
                                             PageParam pageParam) {
        requireLogin(userId);
        return R.ok(submitService.mySubmissions(userId, questionId, sessionId, pageParam));
    }

    private void requireLogin(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
    }
}
