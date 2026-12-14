package com.giuseppesica.maney.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code confirm} must be "DELETE". */
public record DeleteDataRequest(@NotBlank @Size(max = 20) String confirm) {}
