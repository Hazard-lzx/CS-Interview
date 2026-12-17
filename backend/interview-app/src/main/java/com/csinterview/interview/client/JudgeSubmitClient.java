package com.csinterview.interview.client;

import com.csinterview.common.constant.CommonConstants;
import com.csinterview.common.pojo.judge.dto.JudgeSubmitDTO;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * judge 服务提交客户端（面试内代码提交 → 异步判题）。
 *
 * <p>使用静态 URL（容器内为 Docker Compose 服务名，本机默认回环地址），
 * 可通过 JUDGE_SERVICE_URL 覆盖。携带 X-User-Id（judge 侧 requireLogin）。</p>
 */
@FeignClient(name = "interview-judge",
        url = "${judge.service.url:http://127.0.0.1:8082}")
public interface JudgeSubmitClient {

    /** 提交判题：排队即返回 {submissionNo, status=PENDING} */
    @PostMapping("/api/judge/submissions")
    R<JudgeResultVO> submit(@RequestBody JudgeSubmitDTO dto,
                            @RequestHeader(CommonConstants.HEADER_USER_ID) Long userId);
}
