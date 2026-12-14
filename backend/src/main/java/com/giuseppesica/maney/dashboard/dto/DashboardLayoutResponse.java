package com.giuseppesica.maney.dashboard.dto;

import com.giuseppesica.maney.dashboard.model.DashboardLayout;

/** {@code layout} is null until the user saves one: the frontend then shows its default layout. */
public record DashboardLayoutResponse(DashboardLayout layout) {}
