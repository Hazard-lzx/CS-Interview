package com.csinterview.user.controller;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.ResumeUpdateDTO;
import com.csinterview.common.pojo.user.vo.ResumeVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.result.R;
import com.csinterview.user.service.ResumeService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 用户简历管理：上传（multipart，PDF/DOCX ≤10MB）/
 * 列表 / 详情 / 修正 / 激活 / 删除
 */
@RestController
@RequestMapping("/api/resumes")
@RequiredArgsConstructor
public class ResumeController {

    private final ResumeService resumeService;
    private final CurrentUser currentUser;

    /** 上传简历文件 */
       @PostMapping
    public R<ResumeVO> upload(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "请选择简历文件");
        }
        try {
            return R.ok(resumeService.upload(currentUser.userId(), file.getOriginalFilename(),
                    file.getContentType(), file.getBytes()));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "文件读取失败");
        }
    }

    /** 获取用户所有简历列表 */
       @GetMapping
    public R<List<ResumeVO>> list() {
        return R.ok(resumeService.list(currentUser.userId()));
    }

    /** 获取用户指定简历详情 */
    @GetMapping("/{id}")
    public R<ResumeVO> detail(@PathVariable Long id) {
        return R.ok(resumeService.detail(currentUser.userId(), id));
    }

    /** 更新用户指定简历 */
       @PutMapping("/{id}")
    public R<ResumeVO> update(@PathVariable Long id, @Valid @RequestBody ResumeUpdateDTO dto) {
        return R.ok(resumeService.update(currentUser.userId(), id, dto));
    }

    /** 重新解析原始文件（覆盖已有解析/修正结果） */
    @PostMapping("/{id}/reparse")
    public R<ResumeVO> reparse(@PathVariable Long id) {
        return R.ok(resumeService.reparse(currentUser.userId(), id));
    }

    /** 激活用户指定简历 */
    @PutMapping("/{id}/activate")
    public R<ResumeVO> activate(@PathVariable Long id) {
        return R.ok(resumeService.activate(currentUser.userId(), id));
    }

    /** 删除用户指定简历 */
       @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        resumeService.delete(currentUser.userId(), id);
        return R.ok();
    }
}
