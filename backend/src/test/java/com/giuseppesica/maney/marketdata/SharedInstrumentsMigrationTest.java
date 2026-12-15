package com.giuseppesica.maney.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V21 against data shaped as before it: migrated up to V20 in a schema of its own, filled, then migrated to V21. The
 * links come from the trades (with the tax settings the instrument had), from allocation targets, and, for an
 * instrument nobody trades, for every user.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@Import(PostgresTestcontainersConfiguration.class)
class SharedInstrumentsMigrationTest {

    private static final String SCHEMA = "v21_check";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .defaultSchema(SCHEMA)
                .target(target)
                .load();
    }

    private long user(String name) {
        return jdbc.queryForObject(
                "insert into " + SCHEMA + ".app_user (username, email, password_hash, created_at, updated_at)"
                        + " values (?, ?, 'x', now(), now()) returning id",
                Long.class,
                name,
                name + "@example.test");
    }

    private long instrument(String isin, String assetClass, String taxRate, String treatment) {
        return jdbc.queryForObject(
                "insert into " + SCHEMA + ".instrument (isin, name, currency, asset_class, tax_rate, tax_treatment,"
                        + " created_at, updated_at, history_loaded_at, exposure_fetched_at, exposure_country_origin)"
                        + " values (?, ?, 'EUR', ?, ?, ?, now(), now(), now(), now(), ?) returning id",
                Long.class,
                isin,
                "Fund " + isin,
                assetClass,
                new BigDecimal(taxRate),
                treatment,
                isin.endsWith("0003") ? "TYPED" : "JUSTETF");
    }

    private void trade(long userId, long instrumentId) {
        long transaction = jdbc.queryForObject(
                "insert into " + SCHEMA + ".ledger_transaction (user_id, occurred_on, kind, counted, created_at,"
                        + " updated_at) values (?, date '2025-01-02', 'BUY', false, now(), now()) returning id",
                Long.class,
                userId);
        jdbc.update(
                "insert into " + SCHEMA + ".trade (transaction_id, instrument_id, side, quantity, amount)"
                        + " values (?, ?, 'BUY', 1, 100)",
                transaction,
                instrumentId);
    }

    @Test
    void linksComeFromTradesTargetsOrEveryoneAndTheTaxColumnsMove() {
        jdbc.execute("drop schema if exists " + SCHEMA + " cascade");
        flyway("20").migrate();

        long owner = user("owner");
        long partner = user("partner");
        long world = instrument("IE00B4L5Y983", "EQUITY", "0.2600", "FUND");
        long gold = instrument("IE00B4ND3602", "COMMODITY", "0.2600", "OTHER");
        long btp = instrument("IT0005083057", "BOND", "0.1250", "FUND");
        long unused = instrument("LU0000000003", "EQUITY", "0.2600", "FUND");
        trade(owner, world);
        trade(owner, world); // two trades, one link
        trade(partner, world);
        trade(partner, gold);
        // Traded by the owner only; the partner has an allocation target on it.
        trade(owner, btp);
        jdbc.update(
                "insert into " + SCHEMA + ".allocation_target (user_id, target_key, target_pct) values (?, ?, 100)",
                partner,
                "instrument:" + btp);

        // A close derived from a user's "Storico Patrimonio" import, and one from justETF's history.
        for (String[] close : new String[][] {{"2024-01-31", "SHEET"}, {"2024-02-01", "HISTORY"}}) {
            jdbc.update(
                    "insert into " + SCHEMA + ".instrument_price_daily (instrument_id, price_date, close, currency,"
                            + " source) values (?, ?::date, 100, 'EUR', ?)",
                    world,
                    close[0],
                    close[1]);
        }

        flyway("21").migrate();

        assertThat(jdbc.query(
                        "select user_id, instrument_id, tax_rate, tax_treatment from " + SCHEMA
                                + ".user_instrument order by instrument_id, user_id",
                        (rs, i) -> tuple(
                                rs.getLong(1),
                                rs.getLong(2),
                                rs.getBigDecimal(3).stripTrailingZeros(),
                                rs.getString(4))))
                .containsExactly(
                        tuple(owner, world, new BigDecimal("0.26"), "FUND"),
                        tuple(partner, world, new BigDecimal("0.26"), "FUND"),
                        tuple(partner, gold, new BigDecimal("0.26"), "OTHER"),
                        tuple(owner, btp, new BigDecimal("0.125"), "FUND"),
                        tuple(partner, btp, new BigDecimal("0.125"), "FUND"),
                        tuple(owner, unused, new BigDecimal("0.26"), "FUND"),
                        tuple(partner, unused, new BigDecimal("0.26"), "FUND"));

        assertThat(jdbc.queryForList(
                        "select column_name from information_schema.columns where table_schema = ?"
                                + " and table_name = 'instrument'",
                        String.class,
                        SCHEMA))
                .doesNotContain("tax_rate", "tax_treatment")
                .contains("product_type", "listing_resolved_at");
        // Everything is resolved again and gets its history; typed weights are read again.
        assertThat(jdbc.queryForObject(
                        "select count(*) from " + SCHEMA + ".instrument where listing_resolved_at is null"
                                + " and history_loaded_at is null",
                        Integer.class))
                .isEqualTo(4);
        assertThat(jdbc.queryForList(
                        "select isin from " + SCHEMA + ".instrument where exposure_fetched_at is null", String.class))
                .containsExactly("LU0000000003");

        // The sheet's closes are gone (justETF's reloaded history fills those days), and none can be written again.
        assertThat(jdbc.queryForList(
                        "select source from " + SCHEMA + ".instrument_price_daily where instrument_id = ?",
                        String.class,
                        world))
                .containsExactly("HISTORY");
        assertThatThrownBy(() -> jdbc.update(
                        "insert into " + SCHEMA + ".instrument_price_daily (instrument_id, price_date, close, currency,"
                                + " source) values (?, date '2024-03-29', 1, 'EUR', 'SHEET')",
                        world))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }
}
