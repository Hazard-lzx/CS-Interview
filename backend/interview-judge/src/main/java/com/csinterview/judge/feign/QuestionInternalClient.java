package com.csinterview.judge.feign;

import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * 业务单体（interview-app）内部客户端：判题前拉取题目限制 + 全量用例。
 *
 * <p>使用静态 URL（容器内为 Docker Compose 服务名，本机默认回环地址），
 * 可通过 APP_SERVICE_URL 覆盖。</p>
 */
@FeignClient(name = "interview-app",
        url = "${app.service.url:http://127.0.0.1:8081}")
public interface QuestionInternalClient {

    @GetMapping("/internal/questions/{id}/test-cases")
    R<InternalQuestionCasesVO> testCases(@PathVariable("id") Long id,
                                         @RequestHeader("X-Internal-Token") String token);
}
