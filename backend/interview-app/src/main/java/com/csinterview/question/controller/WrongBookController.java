package com.csinterview.question.controller;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.WrongBookReviewDTO;
import com.csinterview.common.pojo.question.vo.WrongBookVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.service.WrongBookService;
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
 * 错题本：分页查询 + 复习打卡
 */
@RestController
@RequestMapping("/api/wrong-book")
@RequiredArgsConstructor
public class WrongBookController {

    private final WrongBookService wrongBookService;

    /** 分页查询：status=1 待消灭 / 0 已掌握，errorTag 按标签模糊过滤，kpId/kpName 按知识点过滤 */
    @GetMapping
    public R<PageResult<WrongBookVO>> page(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestParam(required = false) Integer status,
                                           @RequestParam(required = false) String errorTag,
                                           @RequestParam(required = false) Long kpId,
                                           @RequestParam(required = false) String kpName,
                                           @RequestParam(defaultValue = "1") long pageNum,
                                           @RequestParam(defaultValue = "10") long pageSize) {
        requireLogin(userId);
        long page = Math.max(1, pageNum);
        int size = (int) Math.min(100, Math.max(1, pageSize));
        return R.ok(wrongBookService.page(userId, status, errorTag, kpId, kpName, page, size));
    }

    /** 复习打卡：result=true 已掌握 / false 仍不会（二期接间隔重复） */
    @PostMapping("/{id}/review")
    public R<Void> review(@PathVariable Long id,
                          @Valid @RequestBody WrongBookReviewDTO dto,
                          @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        requireLogin(userId);
        wrongBookService.review(userId, id, dto.getResult());
        return R.ok();
    }

    private void requireLogin(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
    }
}
