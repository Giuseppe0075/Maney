package com.giuseppesica.maney.dashboard.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The saved dashboard layout: after the wipe the user sees the default one. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class DashboardDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    DashboardDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        jdbc.update("delete from dashboard_layout where user_id = ?", userId);
    }
}
