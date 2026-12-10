package com.giuseppesica.maney.investments.controller;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.service.HoldingsService;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/holdings")
public class HoldingsController {

    private final HoldingsService holdingsService;
    private final MarketDataRefresher refresher;
    private final AuthenticationHelper auth;

    public HoldingsController(
            HoldingsService holdingsService, MarketDataRefresher refresher, AuthenticationHelper auth) {
        this.holdingsService = holdingsService;
        this.refresher = refresher;
        this.auth = auth;
    }

    /**
     * Valued at the stored quotes. Prices refresh on demand: if they are stale this starts a background refresh and
     * answers at once with {@code refreshing=true}; the next poll shows the new prices.
     */
    @GetMapping
    public HoldingsResponse holdings(
            Authentication authentication, @RequestParam(defaultValue = "false") boolean includeClosed) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return holdingsService.holdings(userId, includeClosed).withRefreshing(refresher.isRefreshing());
    }
}
