package com.giuseppesica.maney.reporting.controller;

import com.giuseppesica.maney.marketdata.service.ExposureSourceService;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthResponse;
import com.giuseppesica.maney.reporting.dto.PerformanceResponse;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse;
import com.giuseppesica.maney.reporting.service.CashFlowService;
import com.giuseppesica.maney.reporting.service.ExposureReportService;
import com.giuseppesica.maney.reporting.service.NetWorthService;
import com.giuseppesica.maney.reporting.service.PerformanceService;
import com.giuseppesica.maney.reporting.service.PortfolioHistoryService;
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
    private final ExposureReportService exposureReportService;
    private final PortfolioHistoryService portfolioHistoryService;
    private final MarketDataRefresher refresher;
    private final ExposureSourceService exposureSourceService;
    private final AuthenticationHelper auth;

    public ReportController(
            NetWorthService netWorthService,
            CashFlowService cashFlowService,
            PerformanceService performanceService,
            ExposureReportService exposureReportService,
            PortfolioHistoryService portfolioHistoryService,
            MarketDataRefresher refresher,
            ExposureSourceService exposureSourceService,
            AuthenticationHelper auth) {
        this.netWorthService = netWorthService;
        this.cashFlowService = cashFlowService;
        this.performanceService = performanceService;
        this.exposureReportService = exposureReportService;
        this.portfolioHistoryService = portfolioHistoryService;
        this.refresher = refresher;
        this.exposureSourceService = exposureSourceService;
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
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Long accountId) {
        return cashFlowService.cashFlow(auth.currentUserId(authentication), from, to, accountId);
    }

    /** Like {@code /holdings}, starts a background price refresh when quotes are stale and says if one is running. */
    @GetMapping("/performance")
    public PerformanceResponse performance(Authentication authentication) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return performanceService.performance(userId).withRefreshing(refresher.isRefreshing());
    }

    /**
     * Like {@code /holdings}, starts a background price refresh when quotes are stale and says if one is running. Also
     * queues a background read of fund pages linked 30 days ago or more (docs/exposure-sources.md).
     */
    @GetMapping("/exposure")
    public ExposureReportResponse exposure(Authentication authentication) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        exposureSourceService.refreshStaleInBackground();
        return exposureReportService.exposure(userId).withRefreshing(refresher.isRefreshing());
    }

    /**
     * {@code range} is 1D, 1W, 1M, 3M, YTD, 1Y (default) or ALL; or a custom {@code from}-{@code to} (days as
     * {@code yyyy-MM-dd}, both required when either is given; {@code range} is then ignored). Today's point uses the
     * latest quotes, so this also starts a background price refresh when they are stale (the response has no
     * {@code refreshing} flag: the exposure and performance reports shown next to it carry one).
     */
    @GetMapping("/portfolio-history")
    public PortfolioHistoryResponse portfolioHistory(
            Authentication authentication,
            @RequestParam(required = false) String range,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return portfolioHistoryService.history(userId, range, from, to);
    }
}
