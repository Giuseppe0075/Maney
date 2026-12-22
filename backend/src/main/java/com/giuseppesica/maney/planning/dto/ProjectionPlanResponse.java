package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.planning.model.ProjectionPlan;
import java.math.BigDecimal;

/** {@code rate} is the yearly growth in percent. */
public record ProjectionPlanResponse(BigDecimal monthly, BigDecimal rate, int years, BigDecimal goal) {

    /** Before anything is saved: ten years at the usual pace, growing 7% a year. */
    public static final ProjectionPlanResponse DEFAULT =
            new ProjectionPlanResponse(null, new BigDecimal("7"), 10, null);

    public static ProjectionPlanResponse from(ProjectionPlan plan) {
        return new ProjectionPlanResponse(plan.getMonthly(), plan.getGrowthPct(), plan.getYears(), plan.getGoal());
    }
}
