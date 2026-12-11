package com.giuseppesica.maney.illiquidasset.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Other assets (house, car...). The portfolio itself belongs to the user and stays. */
@Component
class IlliquidAssetDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    IlliquidAssetDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        jdbc.update(
                "delete from illiquid_asset where portfolio_id in (select id from portfolio where user_id = ?)",
                userId);
    }
}
