package com.giuseppesica.maney.planning.controller;

import com.giuseppesica.maney.planning.dto.ProjectionPlanRequest;
import com.giuseppesica.maney.planning.dto.ProjectionPlanResponse;
import com.giuseppesica.maney.planning.service.ProjectionPlanService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/projection-plan")
public class ProjectionPlanController {

    private final ProjectionPlanService plans;
    private final AuthenticationHelper auth;

    public ProjectionPlanController(ProjectionPlanService plans, AuthenticationHelper auth) {
        this.plans = plans;
        this.auth = auth;
    }

    /** Always answers: with the defaults when nothing was saved. */
    @GetMapping
    public ProjectionPlanResponse plan(Authentication authentication) {
        return plans.plan(auth.currentUserId(authentication));
    }

    @PutMapping
    public ProjectionPlanResponse save(
            Authentication authentication, @Valid @RequestBody ProjectionPlanRequest request) {
        return plans.save(auth.currentUserId(authentication), request);
    }
}
