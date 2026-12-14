package com.giuseppesica.maney.reporting.controller;

import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthResponse;
import com.giuseppesica.maney.reporting.dto.PerformanceResponse;
import com.giuseppesica.maney.reporting.service.CashFlowService;
import com.giuseppesica.maney.reporting.service.NetWorthService;
import com.giuseppesica.maney.reporting.service.PerformanceService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/reports")
public class ReportController {

    private final NetWorthService netWorthService;
    private final CashFlowService cashFlowService;
    private final PerformanceService performanceService;
    private final MarketDataRefresher refresher;
    private final AuthenticationHelper auth;

    public ReportController(
            NetWorthService netWorthService,
            CashFlowService cashFlowService,
            PerformanceService performanceService,
            MarketDataRefresher refresher,
            AuthenticationHelper auth) {
        this.netWorthService = netWorthService;
        this.cashFlowService = cashFlowService;
        this.performanceService = performanceService;
        this.refresher = refresher;
        this.auth = auth;
    }

    /** Like {@code /holdings}, starts a background price refresh when quotes are stale and says if one is running. */
    @GetMapping("/net-worth")
    public NetWorthResponse netWorth(Authentication authentication) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return netWorthService.current(userId).withRefreshing(refresher.isRefreshing());
    }

    /** Months as {@code yyyy-MM}; both optional. */
    @GetMapping("/net-worth/history")
    public NetWorthHistoryResponse history(
            Authentication authentication,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return netWorthService.history(auth.currentUserId(authentication), from, to);
    }

    /** Months as {@code yyyy-MM}; both optional. */
    @GetMapping("/cash-flow")
    public CashFlowResponse cashFlow(
            Authentication authentication,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return cashFlowService.cashFlow(auth.currentUserId(authentication), from, to);
    }

    /** Like {@code /holdings}, starts a background price refresh when quotes are stale and says if one is running. */
    @GetMapping("/performance")
    public PerformanceResponse performance(Authentication authentication) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return performanceService.performance(userId).withRefreshing(refresher.isRefreshing());
    }
}
