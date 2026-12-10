package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.plan.entity.PlanItem;
import com.csinterview.common.pojo.plan.entity.StudyPlan;
import com.csinterview.common.pojo.plan.entity.UserProfile;
import com.csinterview.common.pojo.plan.vo.AiPlanVO;
import com.csinterview.common.pojo.plan.vo.DashboardVO;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import com.csinterview.common.result.R;
import com.csinterview.plan.mapper.PlanItemMapper;
import com.csinterview.plan.mapper.StudyPlanMapper;
import com.csinterview.plan.mapper.UserProfileMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * LLM 周计划生成（P8）：POST /api/plans/generate 触发后异步执行，
 * 生成完成插入 study_plan/plan_item，前端轮询 GET /api/plans 获取。
 *
 * <p>失败重试 + 降级：LLM 调用失败或输出解析失败
 * 时自动降级为规则模板计划（弱项轮转 × quiz/interview/review 三类任务），
 * 保证用户总能拿到可用计划。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanGenerateService {

    private static final int WEAK_TOP_N = 8;
    private static final int RECENT_PLANS = 3;
    private static final int MAX_ITEMS = 60;
    private static final Set<String> RESOURCE_TYPES = Set.of("quiz", "interview", "review");

    private final StudyPlanMapper planMapper;
    private final PlanItemMapper itemMapper;
    private final UserProfileMapper profileMapper;
    private final MasteryService masteryService;
    private final DashboardService dashboardService;
    private final ObjectMapper objectMapper;

    @Value("${internal-token}")
    private String internalToken;

    @Value("${ai-service.base-url:http://127.0.0.1:8000}")
    private String aiBaseUrl;

    @Value("${ai-service.plan-read-timeout:90s}")
    private Duration readTimeout;

    /** 计划生成单线程池：LLM 生成慢，串行化避免并发打爆上游 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "plan-generate");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /** 触发异步生成（立即返回，结果落库后经 GET /api/plans 可见） */
    public void generateAsync(long userId, int weeks) {
        executor.submit(() -> {
            try {
                generate(userId, weeks);
            } catch (Exception e) {
                log.error("计划生成失败（含降级也失败）, userId={}", userId, e);
            }
        });
    }

    private void generate(long userId, int weeks) {
        long start = System.currentTimeMillis();
        StudyPlan plan;
        AiPlanVO aiPlan = callAiPlan(userId, weeks);
        if (aiPlan != null && aiPlan.getItems() != null && !aiPlan.getItems().isEmpty()) {
            plan = newPlan(userId, weeks, aiPlan.getTitle());
            insertItems(plan, aiPlan.getItems(), weeks);
            log.info("LLM 计划生成成功, userId={} planId={} items={} costMs={}",
                    userId, plan.getId(), aiPlan.getItems().size(), System.currentTimeMillis() - start);
        } else {
            plan = newPlan(userId, weeks, fallbackTitle(userId, weeks));
            insertItems(plan, fallbackItems(weakPoints(userId), weeks), weeks);
            log.info("LLM 计划生成失败已降级规则模板, userId={} planId={} costMs={}",
                    userId, plan.getId(), System.currentTimeMillis() - start);
        }
    }

    /** 调 ai-service /ai/plan/generate；任何失败返回 null（调用方降级） */
    private AiPlanVO callAiPlan(long userId, int weeks) {
        try {
            Map<String, Object> body = buildContext(userId, weeks);
            org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                    new org.springframework.http.client.SimpleClientHttpRequestFactory();
            factory.setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
            factory.setReadTimeout((int) readTimeout.toMillis());
            RestClient client = RestClient.builder()
                    .baseUrl(aiBaseUrl)
                    .requestFactory(factory)
                    .defaultHeader("X-Internal-Token", internalToken)
                    .build();
            R<AiPlanVO> resp = client.post()
                    .uri("/ai/plan/generate")
                    .body(body)
                    .retrieve()
                    .body(R.class);
            if (resp == null || resp.getCode() != 0 || resp.getData() == null) {
                log.warn("ai plan generate 响应异常: {}", resp == null ? "null" : resp.getMessage());
                return null;
            }
            return objectMapper.convertValue(resp.getData(), AiPlanVO.class);
        } catch (Exception e) {
            log.warn("ai plan generate 调用失败（降级规则模板）: {}", e.getMessage());
            return null;
        }
    }

    /** 请求体 + userId（ai-service 侧 resolve_key 需要） */
    private Map<String, Object> buildContext(long userId, int weeks) throws Exception {
        UserProfile profile = profileMapper.selectOne(new LambdaQueryWrapper<UserProfile>()
                .eq(UserProfile::getUserId, userId));
        DashboardVO dashboard = dashboardService.dashboard(userId);

        Map<String, Object> body = new HashMap<>();
        body.put("userId", userId);
        body.put("targetPosition", profile == null ? "backend" : profile.getTargetPosition());
        // ai-service 的 deadline 是 string；RestClient 默认 Jackson 会把 LocalDate 序列化成 [年,月,日]
        body.put("deadline", profile == null || profile.getExamDeadline() == null
                ? null : profile.getExamDeadline().toString());
        body.put("weeks", weeks);
        Map<String, Object> profileStats = new HashMap<>();
        profileStats.put("selfLevel", profile == null ? 2 : profile.getSelfLevel());
        profileStats.put("quizDays", dashboard.getQuizDays());
        profileStats.put("correctRate", dashboard.getOverallCorrectRate());
        body.put("profile", profileStats);
        body.put("weakPoints", dashboard.getWeakPoints().stream()
                .limit(WEAK_TOP_N)
                .map(p -> Map.of("kpId", p.getKpId(), "kpName", p.getKpName(), "mastery", p.getMastery()))
                .toList());
        body.put("recentPlans", recentPlans(userId));
        return body;
    }

    /** 最近几份计划的完成度摘要（P8 规则 6：避免重复安排已掌握内容） */
    private List<String> recentPlans(long userId) {
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getUserId, userId)
                .orderByDesc(StudyPlan::getId)
                .last("LIMIT " + RECENT_PLANS));
        List<String> result = new ArrayList<>();
        for (StudyPlan plan : plans) {
            List<PlanItem> items = itemMapper.selectList(new LambdaQueryWrapper<PlanItem>()
                    .eq(PlanItem::getPlanId, plan.getId()));
            long done = items.stream().filter(i -> Integer.valueOf(1).equals(i.getStatus())).count();
            result.add(String.format("《%s》已完成 %d/%d", plan.getTitle(), done, items.size()));
        }
        return result;
    }

    private List<DashboardVO.KpPoint> weakPoints(long userId) {
        return dashboardService.dashboard(userId).getWeakPoints().stream()
                .limit(WEAK_TOP_N).toList();
    }

    private StudyPlan newPlan(long userId, int weeks, String title) {
        StudyPlan plan = new StudyPlan();
        plan.setUserId(userId);
        plan.setTitle(title);
        UserProfile profile = profileMapper.selectOne(new LambdaQueryWrapper<UserProfile>()
                .eq(UserProfile::getUserId, userId));
        plan.setTargetPosition(profile == null ? "backend" : profile.getTargetPosition());
        plan.setDeadline(profile == null ? null : profile.getExamDeadline());
        try {
            plan.setWeakKpIds(objectMapper.writeValueAsString(
                    weakPoints(userId).stream().map(DashboardVO.KpPoint::getKpId).toList()));
        } catch (Exception e) {
            plan.setWeakKpIds("[]");
        }
        plan.setStatus(1);
        plan.setCreatedAt(LocalDateTime.now());
        planMapper.insert(plan);
        return plan;
    }

    /** LLM 输出落库前收敛：周次/类型/内容长度白名单校验，防御性截断 */
    private void insertItems(StudyPlan plan, List<AiPlanVO.Item> items, int weeks) {
        int count = 0;
        for (AiPlanVO.Item raw : items) {
            if (count >= MAX_ITEMS || raw.getContent() == null || raw.getContent().isBlank()) {
                break;
            }
            int weekNo = raw.getWeekNo() == null ? 1 : Math.max(1, Math.min(weeks, raw.getWeekNo()));
            Integer dayNo = raw.getDayNo() == null ? null
                    : Math.max(1, Math.min(7, raw.getDayNo()));
            String type = raw.getResourceType() == null ? "quiz"
                    : raw.getResourceType().toLowerCase();
            if (!RESOURCE_TYPES.contains(type)) {
                type = "quiz";
            }
            PlanItem item = new PlanItem();
            item.setPlanId(plan.getId());
            item.setWeekNo(weekNo);
            item.setDayNo(dayNo);
            item.setContent(truncate(raw.getContent(), 512));
            item.setKpIds(toJson(raw.getKpIds()));
            item.setResourceType(type);
            item.setResourceId(null);
            item.setStatus(0);
            itemMapper.insert(item);
            count++;
        }
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private String toJson(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(ids.stream()
                    .filter(i -> i != null && i > 0).toList());
        } catch (Exception e) {
            return "[]";
        }
    }

    // ---------------- 降级：规则模板计划 ----------------

    public static String fallbackTitle(long userId, int weeks) {
        return "后端强化 " + weeks + " 周计划（离线模板）";
    }

    /**
     * 规则降级（R6）：弱项按掌握度升序轮转，每周 3 类任务——
     * 八股复习(quiz) + 专题模拟面试(interview) + 错题回顾(review)。
     * 纯静态便于单元测试。
     */
    public static List<AiPlanVO.Item> fallbackItems(List<DashboardVO.KpPoint> weakPoints, int weeks) {
        List<AiPlanVO.Item> items = new ArrayList<>();
        if (weakPoints == null || weakPoints.isEmpty()) {
            weakPoints = List.of(kp(0L, "基础知识", 0.0));
        }
        for (int w = 1; w <= weeks; w++) {
            DashboardVO.KpPoint kp = weakPoints.get((w - 1) % weakPoints.size());
            String name = kp.getKpName() == null || kp.getKpName().isBlank()
                    ? "综合基础" : kp.getKpName();
            items.add(item(w, 1, "重学 " + name + " 核心概念，完成 10 道相关八股题",
                    List.of(kp.getKpId()), "quiz"));
            items.add(item(w, 4, name + " 专题模拟面试（八股面），复盘答错点",
                    List.of(kp.getKpId()), "interview"));
            items.add(item(w, null, "回顾本周错题与弱点笔记，整理 " + name + " 知识卡片",
                    List.of(kp.getKpId()), "review"));
        }
        return items;
    }

    private static DashboardVO.KpPoint kp(Long id, String name, double mastery) {
        DashboardVO.KpPoint p = new DashboardVO.KpPoint();
        p.setKpId(id);
        p.setKpName(name);
        p.setMastery(mastery);
        return p;
    }

    private static AiPlanVO.Item item(int weekNo, Integer dayNo, String content,
                                      List<Long> kpIds, String type) {
        AiPlanVO.Item i = new AiPlanVO.Item();
        i.setWeekNo(weekNo);
        i.setDayNo(dayNo);
        i.setContent(content);
        i.setKpIds(kpIds);
        i.setResourceType(type);
        return i;
    }
}
