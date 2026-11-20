package com.csinterview.plan.service;

import com.csinterview.common.pojo.plan.vo.AiPlanVO;
import com.csinterview.common.pojo.plan.vo.DashboardVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 掌握度算法（EMA + 时间衰减）与计划降级模板单元测试
 * （00-项目计划书 §7：掌握度算法覆盖率 ≥80%）。
 */
class MasteryServiceTest {

    private static final double HALF_LIFE = 14.0;

    @Test
    void firstEventBlendsInitialMastery() {
        // 首次事件：new = 0.7×0.5 + 0.3×score
        double m = MasteryService.nextMastery(0.5, 1.0, 0);
        assertThat(m).isCloseTo(0.7 * 0.5 + 0.3, within(1e-9));
    }

    @Test
    void noDecayWhenSameDay() {
        // 同日连续答对：0.7×0.7 + 0.3×1 = 0.79
        double m = MasteryService.nextMastery(0.7, 1.0, 0);
        assertThat(m).isCloseTo(0.79, within(1e-9));
    }

    @Test
    void halfLifeDecayHalvesMastery() {
        // 14 天不复习：prev 衰减一半后再 EMA
        double m = MasteryService.nextMastery(1.0, 0.0, HALF_LIFE);
        assertThat(m).isCloseTo(0.7 * 0.5, within(1e-9));
    }

    @Test
    void longGapApproachesScore() {
        // 间隔极久：decayed→0，结果趋近 α×score
        double m = MasteryService.nextMastery(1.0, 1.0, 3650);
        assertThat(m).isCloseTo(MasteryService.ALPHA, within(1e-6));
    }

    @Test
    void wrongAnswerPullsMasteryDown() {
        double m = MasteryService.nextMastery(0.6, 0.0, 0);
        assertThat(m).isCloseTo(0.7 * 0.6, within(1e-9));
    }

    @Test
    void resultAlwaysClampedToUnitInterval() {
        assertThat(MasteryService.nextMastery(1.0, 1.0, 0)).isLessThanOrEqualTo(1.0);
        assertThat(MasteryService.nextMastery(0.0, 0.0, 0)).isGreaterThanOrEqualTo(0.0);
    }

    @Test
    void masteryMonotonicWithCorrectRate() {
        // 连续答对比连续答错的掌握度高
        double good = 0.5, bad = 0.5;
        for (int i = 0; i < 10; i++) {
            good = MasteryService.nextMastery(good, 1.0, 0);
            bad = MasteryService.nextMastery(bad, 0.0, 0);
        }
        assertThat(good).isGreaterThan(bad);
    }

    // ---------------- 计划降级模板 ----------------

    private static DashboardVO.KpPoint kp(long id, String name, double mastery) {
        DashboardVO.KpPoint p = new DashboardVO.KpPoint();
        p.setKpId(id);
        p.setKpName(name);
        p.setMastery(mastery);
        return p;
    }

    @Test
    void fallbackCoversAllWeeksAndThreeTaskTypes() {
        List<DashboardVO.KpPoint> weak = List.of(
                kp(21, "MySQL索引", 0.31), kp(45, "TCP拥塞控制", 0.42));
        List<AiPlanVO.Item> items = PlanGenerateService.fallbackItems(weak, 4);

        assertThat(items).hasSize(12); // 每周 3 类任务
        for (int w = 1; w <= 4; w++) {
            int week = w;
            assertThat(items.stream().filter(i -> i.getWeekNo() == week).count()).isEqualTo(3);
        }
        assertThat(items.stream().map(AiPlanVO.Item::getResourceType))
                .containsExactlyInAnyOrder("quiz", "quiz", "quiz", "quiz",
                        "interview", "interview", "interview", "interview",
                        "review", "review", "review", "review");
        // 弱项轮转：第 1 周 MySQL，第 2 周 TCP，第 3 周回到 MySQL
        assertThat(items.get(0).getContent()).contains("MySQL索引");
        assertThat(items.get(3).getContent()).contains("TCP拥塞控制");
        assertThat(items.get(6).getContent()).contains("MySQL索引");
        // 任务绑定弱项知识点 id
        assertThat(items.get(0).getKpIds()).containsExactly(21L);
    }

    @Test
    void fallbackHandlesEmptyWeakPoints() {
        List<AiPlanVO.Item> items = PlanGenerateService.fallbackItems(List.of(), 2);
        assertThat(items).hasSize(6);
        // 空弱项兜底为通用"基础知识"占位
        assertThat(items.get(0).getContent()).contains("基础知识");
        assertThat(items.get(0).getKpIds()).containsExactly(0L);
    }
}
