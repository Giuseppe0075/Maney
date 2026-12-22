package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.planning.model.ProjectionPlan;
import java.math.BigDecimal;

/** {@code rate} is the yearly growth in percent. */
public record ProjectionPlanResponse(BigDecimal monthly, BigDecimal rate, int years, BigDecimal goal) {

    /** Before anything is saved: ten years at the usual pace, without assuming any growth. */
    public static final ProjectionPlanResponse DEFAULT = new ProjectionPlanResponse(null, BigDecimal.ZERO, 10, null);

    public static ProjectionPlanResponse from(ProjectionPlan plan) {
        return new ProjectionPlanResponse(plan.getMonthly(), plan.getGrowthPct(), plan.getYears(), plan.getGoal());
    }
}
