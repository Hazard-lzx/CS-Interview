package com.csinterview.common.pojo.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 学习行为事件：plan 服务消费 plan.behavior.event / judge.result 落库，
 * 是掌握度与画像聚合的可解释数据源（调参后可全量回放重算）。
 */
@Data
@TableName("behavior_event")
public class BehaviorEvent {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** Kafka 重投幂等键；同一条业务事件只能落库一次 */
    private String eventKey;

    private Long userId;

    /** QUIZ / INTERVIEW / JUDGE */
    private String eventType;

    private Long kpId;

    private Long questionId;

    private Long sessionId;

    /** 归一化 0-100 */
    private BigDecimal score;

    /** 1 对 / 0 错 */
    private Integer correct;

    private LocalDateTime createdAt;
}
