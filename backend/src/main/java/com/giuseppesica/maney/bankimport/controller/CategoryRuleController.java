package com.giuseppesica.maney.bankimport.controller;

import com.giuseppesica.maney.bankimport.dto.CategoryRuleRequest;
import com.giuseppesica.maney.bankimport.dto.CategoryRuleResponse;
import com.giuseppesica.maney.bankimport.service.CategoryRuleService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/category-rules")
public class CategoryRuleController {

    private final CategoryRuleService ruleService;
    private final AuthenticationHelper auth;

    public CategoryRuleController(CategoryRuleService ruleService, AuthenticationHelper auth) {
        this.ruleService = ruleService;
        this.auth = auth;
    }

    /** In the order they are tried: priority (higher first), then hits. */
    @GetMapping
    public List<CategoryRuleResponse> list(Authentication authentication) {
        return ruleService.list(auth.currentUserId(authentication));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryRuleResponse create(Authentication authentication, @Valid @RequestBody CategoryRuleRequest request) {
        return ruleService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public CategoryRuleResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody CategoryRuleRequest request) {
        return ruleService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        ruleService.delete(auth.currentUserId(authentication), id);
    }
}
