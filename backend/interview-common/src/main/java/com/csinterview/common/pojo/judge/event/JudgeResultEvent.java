package com.csinterview.common.pojo.judge.event;

import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * judge.result Kafka 消息（03 文档 §6，M8）。
 *
 * <p>judge 服务判题完成后分发；interview 消费（sessionId 非空时回填
 * 面试流 → ai-service /code-result），question 消费（刷题记录，M10）。
 * 判题结果字段与 JudgeResultVO 同构。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class JudgeResultEvent extends JudgeResultVO {

    private Long taskId;

    private Long userId;

    private Long questionId;

    /** 面试内提交时关联会话（刷题直刷为 null） */
    private Long sessionId;
}
