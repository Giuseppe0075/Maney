package com.giuseppesica.maney.demo.controller;

import com.giuseppesica.maney.demo.service.DemoService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/demo")
public class DemoController {

    private final DemoService demoService;
    private final AuthenticationHelper auth;

    public DemoController(DemoService demoService, AuthenticationHelper auth) {
        this.demoService = demoService;
        this.auth = auth;
    }

    /** Replaces everything in a demo account with fresh made-up data; 404 for any other account. */
    @PostMapping("/reset")
    public ResponseEntity<Void> reset(Authentication authentication) {
        demoService.reset(auth.getAuthenticatedUser(authentication));
        return ResponseEntity.noContent().build();
    }
}
