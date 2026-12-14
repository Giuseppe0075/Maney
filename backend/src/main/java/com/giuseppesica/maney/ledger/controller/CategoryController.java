package com.giuseppesica.maney.ledger.controller;

import com.giuseppesica.maney.ledger.dto.CategoryRequest;
import com.giuseppesica.maney.ledger.dto.CategoryResponse;
import com.giuseppesica.maney.ledger.dto.CategoryUsageResponse;
import com.giuseppesica.maney.ledger.service.CategoryService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/categories")
public class CategoryController {

    private final CategoryService categoryService;
    private final AuthenticationHelper auth;

    public CategoryController(CategoryService categoryService, AuthenticationHelper auth) {
        this.categoryService = categoryService;
        this.auth = auth;
    }

    @GetMapping
    public List<CategoryResponse> list(Authentication authentication) {
        return categoryService.list(auth.currentUserId(authentication));
    }

    /** Uses per category by counted transactions of the last {@code days} days (1 to 366), most used first. */
    @GetMapping("/usage")
    public List<CategoryUsageResponse> usage(
            Authentication authentication, @RequestParam(defaultValue = "90") int days) {
        return categoryService.usage(auth.currentUserId(authentication), days);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryResponse create(Authentication authentication, @Valid @RequestBody CategoryRequest request) {
        return categoryService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public CategoryResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody CategoryRequest request) {
        return categoryService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        categoryService.delete(auth.currentUserId(authentication), id);
    }
}
