package com.giuseppesica.maney.illiquidasset.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Other assets (house, car...). The portfolio itself belongs to the user and stays. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class IlliquidAssetDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    IlliquidAssetDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        // A portfolio's key is its user's id.
        jdbc.update("delete from illiquid_asset where portfolio_id = ?", userId);
    }
}
