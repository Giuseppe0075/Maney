package com.giuseppesica.maney.planning.controller;

import com.giuseppesica.maney.planning.dto.BudgetProgressResponse;
import com.giuseppesica.maney.planning.dto.BudgetRequest;
import com.giuseppesica.maney.planning.dto.BudgetResponse;
import com.giuseppesica.maney.planning.service.BudgetService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/budgets")
public class BudgetController {

    private final BudgetService budgetService;
    private final AuthenticationHelper auth;

    public BudgetController(BudgetService budgetService, AuthenticationHelper auth) {
        this.budgetService = budgetService;
        this.auth = auth;
    }

    @GetMapping
    public List<BudgetResponse> list(Authentication authentication) {
        return budgetService.list(auth.currentUserId(authentication));
    }

    /** {@code month} as {@code yyyy-MM}, default the current month. */
    @GetMapping("/progress")
    public BudgetProgressResponse progress(
            Authentication authentication, @RequestParam(required = false) String month) {
        return budgetService.progress(auth.currentUserId(authentication), month);
    }

    @GetMapping("/{id}")
    public BudgetResponse get(Authentication authentication, @PathVariable Long id) {
        return budgetService.get(auth.currentUserId(authentication), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BudgetResponse create(Authentication authentication, @Valid @RequestBody BudgetRequest request) {
        return budgetService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public BudgetResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody BudgetRequest request) {
        return budgetService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        budgetService.delete(auth.currentUserId(authentication), id);
    }
}
