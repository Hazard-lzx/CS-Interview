package com.csinterview.interview.feign;

import com.csinterview.common.pojo.question.vo.RandomQuestionVO;
import com.csinterview.common.result.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * question 服务组卷客户端（M7 上下文包 §3.4）。
 *
 * url 留空走 Nacos 服务发现（lb://interview-question）；
 * 本机联调可用 QUESTION_SERVICE_URL 指定直连地址。
 */
@FeignClient(name = "interview-question", url = "${question.service.url:}")
public interface QuestionClient {

    /**
     * 组卷抽题：简历技能加权（M11）+ 弱项优先 + 随机补齐（降级逻辑在 question 侧）
     */
    @GetMapping("/api/questions/random")
    R<List<RandomQuestionVO>> random(@RequestParam("type") Integer type,
                                     @RequestParam("positionType") String positionType,
                                     @RequestParam("count") Integer count,
                                     @RequestParam(value = "userId", required = false) Long userId,
                                     @RequestParam(value = "weakRatio", required = false) Double weakRatio,
                                     @RequestParam(value = "skills", required = false) String skills,
                                     @RequestParam(value = "boostRatio", required = false) Double boostRatio);
}
