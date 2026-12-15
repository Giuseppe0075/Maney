package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Bank imports (with their rows), saved column mappings, category rules, shared statements and the upload key. */
@Component
@Order(UserDataCleaner.FEATURE_ORDER)
class BankImportDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    BankImportDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        // Rows go with their import (on delete cascade).
        jdbc.update("delete from bank_import where user_id = ?", userId);
        jdbc.update("delete from bank_mapping where user_id = ?", userId);
        jdbc.update("delete from category_rule where user_id = ?", userId);
        jdbc.update("delete from shared_statement where user_id = ?", userId);
        jdbc.update("delete from upload_key where user_id = ?", userId);
    }
}
