package com.giuseppesica.maney.bankimport.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record RowReviewRequest(
        @NotNull @Size(min = 1, max = 20_000) List<@NotNull @Valid RowReview> rows) {}
