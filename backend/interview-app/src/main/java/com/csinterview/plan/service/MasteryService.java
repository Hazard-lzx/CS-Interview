package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.plan.entity.BehaviorEvent;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import com.csinterview.plan.mapper.BehaviorEventMapper;
import com.csinterview.question.mapper.MasterySnapshotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 掌握度模型：行为事件落库 + mastery_snapshot 就地更新。
 *
 * <p>算法：</p>
 * <ul>
 *   <li>时间衰减：距上次更新的天数按半衰期指数衰减
 *       {@code decayed = prev × 2^(-Δdays / 14)}（半衰 14 天，久不复习自然遗忘）</li>
 *   <li>EMA 平滑：{@code new = (1-α) × decayed + α × score01}，α=0.3（单次表现不至大幅跳变）</li>
 *   <li>correctRate：全量样本上 "对" 的比例（correct 为空的事件不计入）</li>
 * </ul>
 *
 * <p>事件按 userId 做 Kafka 分区 Key，同用户串行消费，读-改-写无并发问题；
 * kpId 为空的事件（题目未挂知识点 / 面试整场评分）只落明细，不更新掌握度。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MasteryService {

    /** EMA 平滑系数（α=0.3） */
    public static final double ALPHA = 0.3;

    /** 遗忘半衰期（天）：14 天不复习掌握度衰减一半 */
    public static final double HALF_LIFE_DAYS = 14.0;

    /** 初始掌握度（新知识点首事件前的先验） */
    public static final double INITIAL_MASTERY = 0.5;

    private final BehaviorEventMapper behaviorEventMapper;
    private final MasterySnapshotMapper masterySnapshotMapper;

    /** 单条行为事件处理：落明细 + （kpId 非空时）更新掌握度快照 */
    @Transactional
    public void apply(BehaviorEventMessage msg) {
        try {
            if (!insertEvent(msg)) {
                log.info("duplicate behavior event ignored, eventKey={}", msg.getEventKey());
                return;
            }
        } catch (DuplicateKeyException e) {
            // 唯一键兜住并发重复消费；另一事务已完成明细与掌握度更新。
            log.info("duplicate behavior event rejected by unique key, eventKey={}", msg.getEventKey());
            return;
        }
        if (msg.getKpId() == null) {
            return;
        }
        double score01 = normalizedScore(msg);
        upsertMastery(msg.getUserId(), msg.getKpId(), score01,
                msg.getCorrect(), msg.getEventType());
    }

    private boolean insertEvent(BehaviorEventMessage msg) {
        if (msg.getEventKey() != null
                && behaviorEventMapper.selectCount(new LambdaQueryWrapper<BehaviorEvent>()
                        .eq(BehaviorEvent::getEventKey, msg.getEventKey())) > 0) {
            return false;
        }
        BehaviorEvent event = new BehaviorEvent();
        event.setEventKey(msg.getEventKey());
        event.setUserId(msg.getUserId());
        event.setEventType(msg.getEventType());
        event.setKpId(msg.getKpId());
        event.setQuestionId(msg.getQuestionId());
        event.setSessionId(msg.getSessionId());
        event.setScore(msg.getScore() == null ? null
                : BigDecimal.valueOf(msg.getScore()).setScale(2, RoundingMode.HALF_UP));
        event.setCorrect(msg.getCorrect());
        event.setCreatedAt(LocalDateTime.now());
        behaviorEventMapper.insert(event);
        return true;
    }

    private void upsertMastery(Long userId, Long kpId, double score01,
                               Integer correct, String evidenceType) {
        MasterySnapshot snapshot = masterySnapshotMapper.selectOne(
                new LambdaQueryWrapper<MasterySnapshot>()
                        .eq(MasterySnapshot::getUserId, userId)
                        .eq(MasterySnapshot::getKpId, kpId));

        LocalDateTime now = LocalDateTime.now();
        if (snapshot == null) {
            snapshot = new MasterySnapshot();
            snapshot.setUserId(userId);
            snapshot.setKpId(kpId);
            snapshot.setMasteryScore(toDecimal(
                    (1 - ALPHA) * INITIAL_MASTERY + ALPHA * score01));
            snapshot.setCorrectRate(correct == null ? null
                    : toDecimal(correct));
            snapshot.setSampleCount(1);
            snapshot.setEvidenceType(evidenceType);
            snapshot.setUpdatedAt(now);
            masterySnapshotMapper.insert(snapshot);
            return;
        }

        double days = Math.max(0, Duration.between(snapshot.getUpdatedAt(), now).toMillis()
                / (double) Duration.ofDays(1).toMillis());
        double updated = nextMastery(snapshot.getMasteryScore().doubleValue(), score01, days);
        snapshot.setMasteryScore(toDecimal(updated));
        if (correct != null) {
            int n = snapshot.getSampleCount();
            double prevRate = snapshot.getCorrectRate() == null ? 0
                    : snapshot.getCorrectRate().doubleValue();
            // sampleCount 是 mastery 样本数，correctRate 用同一批样本近似（对/错事件计数）
            double rate = (prevRate * n + correct) / (n + 1);
            snapshot.setCorrectRate(toDecimal(rate));
        }
        snapshot.setSampleCount(snapshot.getSampleCount() + 1);
        snapshot.setEvidenceType(evidenceType);
        snapshot.setUpdatedAt(now);
        masterySnapshotMapper.updateById(snapshot);
    }

    /**
     * 纯函数：EMA + 时间衰减（供单元测试）。
     *
     * @param prevMastery 上次掌握度 0-1
     * @param score01     本次表现归一化 0-1
     * @param daysSince   距上次更新的天数
     * @return 新掌握度 0-1
     */
    public static double nextMastery(double prevMastery, double score01, double daysSince) {
        double decayed = prevMastery * Math.pow(2, -daysSince / HALF_LIFE_DAYS);
        double updated = (1 - ALPHA) * decayed + ALPHA * score01;
        return Math.max(0, Math.min(1, updated));
    }

    /** score 优先，缺失时用 correct 派生（对=1 错=0） */
    private double normalizedScore(BehaviorEventMessage msg) {
        if (msg.getScore() != null) {
            return Math.max(0, Math.min(100, msg.getScore())) / 100.0;
        }
        if (msg.getCorrect() != null) {
            return msg.getCorrect() >= 1 ? 1.0 : 0.0;
        }
        return 0.0;
    }

    private static BigDecimal toDecimal(double v) {
        return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP);
    }

    /** 仅测试/工具使用：批量重放（一期未启用，占位明确语义） */
    public List<BehaviorEvent> eventsOf(Long userId) {
        return behaviorEventMapper.selectList(new LambdaQueryWrapper<BehaviorEvent>()
                .eq(BehaviorEvent::getUserId, userId)
                .orderByAsc(BehaviorEvent::getId));
    }
}
