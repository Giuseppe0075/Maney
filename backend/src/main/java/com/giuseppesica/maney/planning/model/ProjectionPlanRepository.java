package com.giuseppesica.maney.planning.model;

import org.springframework.data.jpa.repository.JpaRepository;

/** Keyed by user id, so {@code findById(userId)} is scoped to the user. */
public interface ProjectionPlanRepository extends JpaRepository<ProjectionPlan, Long> {}
