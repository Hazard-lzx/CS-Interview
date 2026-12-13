package com.csinterview.question.controller;

import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.WrongBookReviewDTO;
import com.csinterview.common.pojo.question.vo.WrongBookVO;
import com.csinterview.common.result.R;
import com.csinterview.question.service.WrongBookService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 错题本：分页查询 + 复习打卡。
 */
@RestController
@RequestMapping("/api/wrong-book")
@RequiredArgsConstructor
public class WrongBookController {

    private final WrongBookService wrongBookService;
    private final CurrentUser currentUser;

    @GetMapping
    public R<PageResult<WrongBookVO>> page(@RequestParam(required = false) Integer status,
                                           @RequestParam(required = false) String errorTag,
                                           @RequestParam(required = false) Long kpId,
                                           @RequestParam(required = false) String kpName,
                                           PageParam pageParam) {
        return R.ok(wrongBookService.page(
                currentUser.userId(), status, errorTag, kpId, kpName, pageParam));
    }

    @PostMapping("/{id}/review")
    public R<Void> review(@PathVariable Long id,
                          @Valid @RequestBody WrongBookReviewDTO dto) {
        wrongBookService.review(currentUser.userId(), id, dto.getResult());
        return R.ok();
    }
}
