package com.csinterview.question.controller;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.question.dto.QuestionAdminDTO;
import com.csinterview.common.pojo.question.vo.QuestionAdminVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.question.service.QuestionAdminService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端题目维护（需 admin 角色，网关鉴权 + 角色校验）
 */
@RestController
@RequestMapping("/api/admin/questions")
@RequiredArgsConstructor
public class QuestionAdminController {

    private final QuestionAdminService adminService;

    /** 分页查询（含下架题，支持多条件过滤） */
    @GetMapping
    public R<PageResult<QuestionAdminVO>> list(
            @RequestParam(required = false) Long id,
            @RequestParam(required = false) String positionType,
            @RequestParam(required = false) Integer type,
            @RequestParam(required = false) Integer difficulty,
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        long page = Math.max(1, pageNum);
        int size = (int) Math.min(100, Math.max(1, pageSize));
        return R.ok(adminService.adminList(id, positionType, type, difficulty, status,
                (page - 1) * size, size));
    }

    /** 题目详情（含选项与知识点，纠错核对用） */
    @GetMapping("/{id}")
    public R<QuestionAdminVO> detail(@PathVariable Long id,
                                     @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return R.ok(adminService.getDetail(id));
    }

    /** 新建题目（source=admin） */
    @PostMapping
    public R<Long> create(@Valid @RequestBody QuestionAdminDTO dto,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return R.ok(adminService.create(dto));
    }

    /** 更新题目（纠错采纳后的修正落地） */
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody QuestionAdminDTO dto,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        adminService.update(id, dto);
        return R.ok();
    }

    /** 上架 */
    @PutMapping("/{id}/online")
    public R<Void> online(@PathVariable Long id,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        adminService.changeStatus(id, true);
        return R.ok();
    }

    /** 下架 */
    @PutMapping("/{id}/offline")
    public R<Void> offline(@PathVariable Long id,
                           @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        adminService.changeStatus(id, false);
        return R.ok();
    }

    /** 删除（有刷题记录的题拒绝物理删除） */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id,
                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        adminService.delete(id);
        return R.ok();
    }

    private void requireAdmin(String role) {
        // 网关透传的 X-User-Role 为角色数值字面量（0学生 1管理员）
        if (!String.valueOf(CommonConstants.ROLE_ADMIN).equals(role)) {
            throw new BizException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
