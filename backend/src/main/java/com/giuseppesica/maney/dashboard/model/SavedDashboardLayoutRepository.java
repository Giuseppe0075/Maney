package com.giuseppesica.maney.dashboard.model;

import org.springframework.data.jpa.repository.JpaRepository;

/** Keyed by user id, so {@code findById(userId)} is scoped to the user. */
public interface SavedDashboardLayoutRepository extends JpaRepository<SavedDashboardLayout, Long> {}
