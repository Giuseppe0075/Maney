package com.giuseppesica.maney.planning.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Recurring templates (with their occurrences and tags), budgets, allocation targets and the projection's plan. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class PlanningDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    PlanningDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        // Occurrences and template tags go with their template (on delete cascade).
        jdbc.update("delete from recurring_template where user_id = ?", userId);
        jdbc.update("delete from budget where user_id = ?", userId);
        jdbc.update("delete from allocation_target where user_id = ?", userId);
        jdbc.update("delete from allocation_setting where user_id = ?", userId);
        jdbc.update("delete from projection_plan where user_id = ?", userId);
    }
}
