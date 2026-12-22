package com.giuseppesica.maney.planning.service;

import com.giuseppesica.maney.planning.dto.ProjectionPlanRequest;
import com.giuseppesica.maney.planning.dto.ProjectionPlanResponse;
import com.giuseppesica.maney.planning.model.ProjectionPlan;
import com.giuseppesica.maney.planning.model.ProjectionPlanRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the assumptions of the net worth projection; the projection itself is drawn by the frontend. */
@Service
@Transactional
public class ProjectionPlanService {

    private final ProjectionPlanRepository plans;

    public ProjectionPlanService(ProjectionPlanRepository plans) {
        this.plans = plans;
    }

    @Transactional(readOnly = true)
    public ProjectionPlanResponse plan(Long userId) {
        return plans.findById(userId).map(ProjectionPlanResponse::from).orElse(ProjectionPlanResponse.DEFAULT);
    }

    public ProjectionPlanResponse save(Long userId, ProjectionPlanRequest request) {
        ProjectionPlan plan = plans.findById(userId).orElseGet(() -> new ProjectionPlan(userId));
        plan.setMonthly(request.monthly());
        plan.setGrowthPct(request.rate());
        plan.setYears(request.years());
        plan.setGoal(request.goal());
        return ProjectionPlanResponse.from(plans.save(plan));
    }
}
