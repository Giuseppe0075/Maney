package com.giuseppesica.maney.dashboard.controller;

import com.giuseppesica.maney.dashboard.dto.DashboardLayoutResponse;
import com.giuseppesica.maney.dashboard.model.DashboardLayout;
import com.giuseppesica.maney.dashboard.service.DashboardLayoutService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/dashboard/layout")
public class DashboardLayoutController {

    private final DashboardLayoutService layoutService;
    private final AuthenticationHelper auth;

    public DashboardLayoutController(DashboardLayoutService layoutService, AuthenticationHelper auth) {
        this.layoutService = layoutService;
        this.auth = auth;
    }

    @GetMapping
    public DashboardLayoutResponse layout(Authentication authentication) {
        return layoutService.layout(auth.currentUserId(authentication));
    }

    @PutMapping
    public DashboardLayoutResponse save(Authentication authentication, @Valid @RequestBody DashboardLayout layout) {
        return layoutService.save(auth.currentUserId(authentication), layout);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(Authentication authentication) {
        layoutService.reset(auth.currentUserId(authentication));
    }
}
