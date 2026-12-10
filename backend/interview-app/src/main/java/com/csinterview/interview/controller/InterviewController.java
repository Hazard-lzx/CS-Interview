package com.csinterview.interview.controller;

import com.csinterview.common.pojo.PageParam;
import com.csinterview.common.pojo.PageResult;
import com.csinterview.common.pojo.interview.dto.CodeSubmitDTO;
import com.csinterview.common.pojo.interview.dto.InterviewCreateDTO;
import com.csinterview.common.pojo.interview.dto.MessageSendDTO;
import com.csinterview.common.pojo.interview.vo.InterviewCreateVO;
import com.csinterview.common.pojo.interview.vo.InterviewDetailVO;
import com.csinterview.common.pojo.interview.vo.InterviewReportVO;
import com.csinterview.common.pojo.interview.vo.InterviewSessionVO;
import com.csinterview.common.pojo.interview.vo.InterviewStatsVO;
import com.csinterview.common.result.R;
import com.csinterview.interview.service.InterviewReportService;
import com.csinterview.interview.service.InterviewSessionService;
import com.csinterview.interview.service.InterviewStreamService;
import com.csinterview.user.support.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 面试会话接口：
 * 会话 CRUD + SSE 通道/发言/结束 + 代码提交 + 报告查询。
 */
@Validated
@RestController
@RequestMapping("/api/interviews")
@RequiredArgsConstructor
public class InterviewController {

    private final InterviewSessionService sessionService;
    private final InterviewStreamService streamService;
    private final InterviewReportService reportService;
    private final CurrentUser currentUser;

    /**
     * 创建面试会话：组卷（调 question /random）+ 落库。
     * 只落库不调 ai-service，首次连 /stream 后产出开场白。
     */
    @PostMapping
    public R<InterviewCreateVO> create(@Valid @RequestBody InterviewCreateDTO dto) {
        return R.ok(sessionService.create(currentUser.userId(), dto));
    }

    /** 我的面试历史分页；active=true 表示未完成（待开始/进行中/中断可恢复） */
    @GetMapping
    public R<PageResult<InterviewSessionVO>> page(@RequestParam(required = false) Integer status,
                                                   @RequestParam(required = false) Boolean active,
                                                   PageParam param) {
        return R.ok(sessionService.page(currentUser.userId(), status, active, param));
    }

    /** 面试统计 */
    @GetMapping("/stats")
    public R<InterviewStatsVO> stats() {
        return R.ok(sessionService.stats(currentUser.userId()));
    }

    /** 会话详情（含消息回放，断线重连/历史查看用） */
    @GetMapping("/{id}")
    public R<InterviewDetailVO> detail(@PathVariable("id") Long id) {
        return R.ok(sessionService.detail(currentUser.userId(), id));
    }

    /* ---------------- SSE 双通道桥接 ---------------- */

    /**
     * SSE 面试对话流。事件类型：
     * token/stage/message_done/interrupt/final/error/ping。
     * 首次连接触发 /start 开场白；断线重连按 /state 回放摘要。
     */
    @GetMapping(value = "/{id}/stream", produces = "text/event-stream")
    public SseEmitter stream(@PathVariable("id") Long id) {
        return streamService.openStream(currentUser.userId(), id);
    }

    /**
     * 用户发言：落库用户消息，AI 回复经 SSE 通道流式推送
     * （不在本 HTTP 响应里）。响应仅表示消息已接收。
     */
    @PostMapping("/{id}/messages")
    public R<Long> sendMessage(@PathVariable("id") Long id,
                               @Valid @RequestBody MessageSendDTO dto) {
        long messageId = streamService.sendMessage(
                currentUser.userId(), id, dto.getRequestId(), dto.getContent());
        return R.ok(messageId);
    }

    /** 主动结束（进入收尾 + final 事件 + 报告占位生成） */
    @PostMapping("/{id}/end")
    public R<Void> end(@PathVariable("id") Long id) {
        streamService.end(currentUser.userId(), id);
        return R.ok();
    }

    /**
     * 算法环节提交代码：提交后转 judge 异步判题，
     * 判完回填 ai-service /code-result，AI 点评经 SSE 通道流式推送。
     * action=skip 时跳过本题（记 0 分，不调判题）。
     */
    @PostMapping("/{id}/code-submit")
    public R<Void> codeSubmit(@PathVariable("id") Long id,
                              @Valid @RequestBody CodeSubmitDTO dto) {
        streamService.codeSubmit(currentUser.userId(), id, dto);
        return R.ok();
    }

    /**
     * 查询面试报告：status 0生成中（前端轮询）/ 1完成 / 2失败。
     * 面试未结束时返回 data=null。
     */
    @GetMapping("/{id}/report")
    public R<InterviewReportVO> report(@PathVariable("id") Long id) {
        long userId = currentUser.userId();
        sessionService.requireOwned(userId, id);
        return R.ok(reportService.get(id));
    }
}
