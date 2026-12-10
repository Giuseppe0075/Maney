package com.giuseppesica.maney.investments.controller;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.service.HoldingsService;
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
    private final AuthenticationHelper auth;

    public HoldingsController(HoldingsService holdingsService, AuthenticationHelper auth) {
        this.holdingsService = holdingsService;
        this.auth = auth;
    }

    @GetMapping
    public HoldingsResponse holdings(
            Authentication authentication, @RequestParam(defaultValue = "false") boolean includeClosed) {
        return holdingsService.holdings(auth.currentUserId(authentication), includeClosed);
    }
}
