package com.csinterview.interview.feign;

import com.csinterview.common.pojo.judge.dto.JudgeSubmitDTO;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * judge 服务提交客户端（M8：面试内代码提交 → 异步判题）。
 *
 * <p>url 留空走 Nacos 服务发现（lb://interview-judge）；
 * 本机联调可用 JUDGE_SERVICE_URL 指定直连地址。携带 X-User-Id
 * （judge 侧 requireLogin）。</p>
 */
@FeignClient(name = "interview-judge", url = "${judge.service.url:}")
public interface JudgeSubmitClient {

    /** 提交判题：排队即返回 {submissionNo, status=PENDING} */
    @PostMapping("/api/judge/submissions")
    R<JudgeResultVO> submit(@RequestBody JudgeSubmitDTO dto,
                            @RequestHeader("X-User-Id") Long userId);
}
