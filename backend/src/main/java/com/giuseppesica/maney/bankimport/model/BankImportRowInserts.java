package com.giuseppesica.maney.bankimport.model;

import java.sql.Array;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Inserts the staged rows of an upload in JDBC batches. {@code bank_import_row} ids are identity columns, so Hibernate
 * would send one {@code INSERT ... RETURNING} per row: on a 2000-row file that was most of the upload's time. The
 * caller reads the rows back with their ids ({@link BankImportRowRepository#findByBankImportIdOrderByRowNumberAscIdAsc}).
 * Runs in the caller's transaction; the import itself must already be inserted.
 */
@Repository
public class BankImportRowInserts {

    private static final int BATCH_SIZE = 500;

    private static final String INSERT = """
            insert into bank_import_row
                (import_id, row_number, booked_on, amount, currency, description, counterparty, external_id,
                 fingerprint, status, kind, category_id, transfer_account_id, note, tags, suggestion_source,
                 suggested_rule_id, duplicate_of, transaction_id, merchant_category)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbc;

    public BankImportRowInserts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertAll(List<BankImportRow> rows) {
        jdbc.batchUpdate(INSERT, rows, BATCH_SIZE, BankImportRowInserts::bind);
    }

    private static void bind(PreparedStatement ps, BankImportRow r) throws SQLException {
        ps.setLong(1, r.getBankImport().getId());
        ps.setInt(2, r.getRowNumber());
        ps.setDate(3, Date.valueOf(r.getBookedOn()));
        ps.setBigDecimal(4, r.getAmount());
        ps.setString(5, r.getCurrency());
        ps.setString(6, r.getDescription());
        ps.setString(7, r.getCounterparty());
        ps.setString(8, r.getExternalId());
        ps.setString(9, r.getFingerprint());
        ps.setString(10, r.getStatus().name());
        ps.setString(11, r.getKind().name());
        setLong(ps, 12, r.getCategoryId());
        setLong(ps, 13, r.getTransferAccountId());
        ps.setString(14, r.getNote());
        Array tags = ps.getConnection().createArrayOf("text", r.getTags().toArray());
        ps.setArray(15, tags);
        ps.setString(16, r.getSuggestionSource().name());
        setLong(ps, 17, r.getSuggestedRuleId());
        setLong(ps, 18, r.getDuplicateOf());
        setLong(ps, 19, r.getTransactionId());
        ps.setString(20, r.getMerchantCategory());
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }
}
