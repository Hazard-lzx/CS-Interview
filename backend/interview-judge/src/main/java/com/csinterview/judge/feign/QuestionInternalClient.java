package com.csinterview.judge.feign;

import com.csinterview.common.pojo.question.vo.InternalQuestionCasesVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * question 服务内部客户端（M8：判题前拉取题目限制 + 全量用例）。
 *
 * <p>url 留空走 Nacos 服务发现（lb://interview-question）；
 * 本机联调可用 QUESTION_SERVICE_URL 指定直连地址。</p>
 */
@FeignClient(name = "interview-question", url = "${question.service.url:}")
public interface QuestionInternalClient {

    @GetMapping("/internal/questions/{id}/test-cases")
    R<InternalQuestionCasesVO> testCases(@PathVariable("id") Long id,
                                         @RequestHeader("X-Internal-Token") String token);
}
