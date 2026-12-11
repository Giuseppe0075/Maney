package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Transactions (with their postings, tags and trades), accounts, tags and categories. */
@Component
@Order(UserDataCleaner.LEDGER_ORDER)
class LedgerDataCleaner implements UserDataCleaner {

    private final JdbcTemplate jdbc;

    LedgerDataCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteData(Long userId) {
        // Postings, transaction tags and trades go with their transaction (on delete cascade).
        jdbc.update("delete from ledger_transaction where user_id = ?", userId);
        jdbc.update("delete from account where user_id = ?", userId);
        jdbc.update("delete from tag where user_id = ?", userId);
        jdbc.update("delete from category where user_id = ? and parent_id is not null", userId);
        jdbc.update("delete from category where user_id = ?", userId);
    }
}
