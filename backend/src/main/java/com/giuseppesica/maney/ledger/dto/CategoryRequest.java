package com.giuseppesica.maney.ledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code parentId} null makes a top-level category; otherwise a subcategory of that (top-level) category. {@code hint}:
 * what goes in the category, in the user's words (blank or missing clears it).
 */
public record CategoryRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 16) String emoji,
        Long parentId,
        @Size(max = 500) String hint) {}
