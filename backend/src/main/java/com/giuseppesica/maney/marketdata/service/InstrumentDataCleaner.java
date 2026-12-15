package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The user's instrument list (links and tax settings); the shared instruments and their data stay. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class InstrumentDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    InstrumentDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        jdbc.update("delete from user_instrument where user_id = ?", userId);
    }
}
