package com.giuseppesica.maney.ledger.dto;

import java.util.List;

public record CategoryResponse(
        Long id, String name, String emoji, Long parentId, String hint, List<CategoryResponse> children) {}
