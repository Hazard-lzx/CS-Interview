package com.csinterview.question.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.CorrectionHandleDTO;
import com.csinterview.common.pojo.question.dto.QuestionCorrectionDTO;
import com.csinterview.common.pojo.question.vo.QuestionCorrectionVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuestionCorrectionService;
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
 * 题目纠错：登录用户提交、查看自己的提交；管理端处理
 */
@RestController
@RequestMapping("/api/questions/{questionId}/corrections")
@RequiredArgsConstructor
public class QuestionCorrectionController {

    private final QuestionCorrectionService correctionService;

    /** 提交纠错 */
    @PostMapping
    public R<Long> submit(@PathVariable Long questionId,
                          @Valid @RequestBody QuestionCorrectionDTO dto,
                          @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        requireLogin(userId);
        return R.ok(correctionService.submit(userId, questionId, dto));
    }

    /** 我的纠错提交 */
    @GetMapping("/mine")
    public R<PageResult<QuestionCorrectionVO>> mine(@PathVariable Long questionId,
                                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                    @RequestParam(defaultValue = "1") long pageNum,
                                                    @RequestParam(defaultValue = "10") long pageSize) {
        requireLogin(userId);
        long page = Math.max(1, pageNum);
        int size = (int) Math.min(100, Math.max(1, pageSize));
        return R.ok(correctionService.myList(userId, (page - 1) * size, size));
    }

    /** 管理端：该题的纠错列表 */
    @GetMapping
    public R<PageResult<QuestionCorrectionVO>> list(@PathVariable Long questionId,
                                                    @RequestParam(required = false) Integer status,
                                                    @RequestParam(defaultValue = "1") long pageNum,
                                                    @RequestParam(defaultValue = "10") long pageSize,
                                                    @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        long page = Math.max(1, pageNum);
        int size = (int) Math.min(100, Math.max(1, pageSize));
        // 复用管理端列表（按题过滤在服务层通过 wrapper 传入前简化为全量状态过滤）
        return R.ok(correctionService.adminListByQuestion(questionId, status,
                (page - 1) * size, size));
    }

    /** 管理端：处理纠错（采纳/驳回） */
    @PostMapping("/{correctionId}/handle")
    public R<Void> handle(@PathVariable Long questionId,
                          @PathVariable Long correctionId,
                          @Valid @RequestBody CorrectionHandleDTO dto,
                          @RequestHeader(value = "X-User-Id", required = false) Long userId,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        requireLogin(userId);
        correctionService.handle(correctionId, userId, dto);
        return R.ok();
    }

    private void requireLogin(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
    }

    private void requireAdmin(String role) {
        // 网关透传的 X-User-Role 为角色数值字面量（0学生 1管理员）
        if (!String.valueOf(CommonConstants.ROLE_ADMIN).equals(role)) {
            throw new BizException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
