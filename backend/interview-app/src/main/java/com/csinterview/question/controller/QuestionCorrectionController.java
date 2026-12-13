package com.csinterview.question.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.CorrectionHandleDTO;
import com.csinterview.common.pojo.question.dto.QuestionCorrectionDTO;
import com.csinterview.common.pojo.question.vo.QuestionCorrectionVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuestionCorrectionService;
import com.csinterview.user.support.CurrentUser;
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
 * 题目纠错：用户提交、查看自己的提交，管理员处理。
 */
@RestController
@RequestMapping("/api/questions/{questionId}/corrections")
@RequiredArgsConstructor
public class QuestionCorrectionController {

    private final QuestionCorrectionService correctionService;
    private final CurrentUser currentUser;

    @PostMapping
    public R<Long> submit(@PathVariable Long questionId,
                          @Valid @RequestBody QuestionCorrectionDTO dto) {
        return R.ok(correctionService.submit(currentUser.userId(), questionId, dto));
    }

    @GetMapping("/mine")
    public R<PageResult<QuestionCorrectionVO>> mine(@PathVariable Long questionId,
                                                    PageParam pageParam) {
        return R.ok(correctionService.myList(currentUser.userId(), pageParam));
    }

    @GetMapping
    public R<PageResult<QuestionCorrectionVO>> list(
            @PathVariable Long questionId,
            @RequestParam(required = false) Integer status,
            PageParam pageParam,
            @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return R.ok(correctionService.adminListByQuestion(questionId, status, pageParam));
    }

    @PostMapping("/{correctionId}/handle")
    public R<Void> handle(@PathVariable Long questionId,
                          @PathVariable Long correctionId,
                          @Valid @RequestBody CorrectionHandleDTO dto,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        correctionService.handle(correctionId, currentUser.userId(), dto);
        return R.ok();
    }

    private void requireAdmin(String role) {
        if (!String.valueOf(CommonConstants.ROLE_ADMIN).equals(role)) {
            throw new BizException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
