package com.csinterview.plan.feign;

import com.csinterview.common.pojo.plan.vo.KpNameVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * question 服务内部接口客户端（M9）。
 *
 * url 留空走 Nacos 服务发现；本机联调可用 QUESTION_SERVICE_URL 指定直连地址。
 * internal 接口不经网关，需携带 X-Internal-Token。
 */
@FeignClient(name = "interview-question", url = "${question.service.url:}")
public interface QuestionInternalClient {

    /** 知识点名批量查询（dashboard 弱项/强项展示） */
    @GetMapping("/internal/kps/batch")
    R<List<KpNameVO>> kpNames(@RequestParam("ids") List<Long> ids,
                              @RequestHeader("X-Internal-Token") String internalToken);

    /** 题目关联知识点 id（judge.result → JUDGE 行为事件） */
    @GetMapping("/internal/questions/{id}/kp-ids")
    R<List<Long>> questionKpIds(@PathVariable("id") Long questionId,
                                @RequestHeader("X-Internal-Token") String internalToken);
}
