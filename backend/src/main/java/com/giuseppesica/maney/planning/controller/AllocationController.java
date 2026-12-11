package com.giuseppesica.maney.planning.controller;

import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.planning.dto.AllocationResponse;
import com.giuseppesica.maney.planning.dto.AllocationTargetsRequest;
import com.giuseppesica.maney.planning.dto.AllocationTargetsResponse;
import com.giuseppesica.maney.planning.service.AllocationService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/allocation")
public class AllocationController {

    private final AllocationService allocationService;
    private final MarketDataRefresher refresher;
    private final AuthenticationHelper auth;

    public AllocationController(
            AllocationService allocationService, MarketDataRefresher refresher, AuthenticationHelper auth) {
        this.allocationService = allocationService;
        this.refresher = refresher;
        this.auth = auth;
    }

    /**
     * Like {@code /holdings}, starts a background price refresh when quotes are stale and says if one is running.
     * {@code amount}: the contribution to split (optional).
     */
    @GetMapping
    public AllocationResponse allocation(
            Authentication authentication, @RequestParam(required = false) BigDecimal amount) {
        Long userId = auth.currentUserId(authentication);
        refresher.refreshIfStale();
        return allocationService.allocation(userId, amount).withRefreshing(refresher.isRefreshing());
    }

    @GetMapping("/targets")
    public AllocationTargetsResponse targets(Authentication authentication) {
        return allocationService.targets(auth.currentUserId(authentication));
    }

    /** Replaces the whole set (an empty list clears it). */
    @PutMapping("/targets")
    public AllocationTargetsResponse replaceTargets(
            Authentication authentication, @Valid @RequestBody AllocationTargetsRequest request) {
        return allocationService.replaceTargets(auth.currentUserId(authentication), request);
    }
}
