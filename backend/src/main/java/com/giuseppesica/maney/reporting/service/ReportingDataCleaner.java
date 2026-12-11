package com.giuseppesica.maney.reporting.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sheet's month-end figures. The closes imported with them are shared prices and stay. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class ReportingDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    ReportingDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        jdbc.update("delete from net_worth_reference where user_id = ?", userId);
    }
}
