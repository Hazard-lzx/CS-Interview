package com.csinterview.plan.controller;

import com.csinterview.common.pojo.plan.vo.DashboardVO;
import com.csinterview.common.result.R;
import com.csinterview.plan.service.DashboardService;
import com.csinterview.user.support.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学习仪表盘
 */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;
    private final CurrentUser currentUser;

    /** 获取用户学习仪表盘 */
    @GetMapping
    public R<DashboardVO> dashboard() {
        return R.ok(dashboardService.dashboard(currentUser.userId()));
    }
}
