package com.giuseppesica.maney.marketdata.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Insert-or-update of provider data with Postgres {@code on conflict}, so concurrent refreshes of the same instrument
 * do not fail on the primary key.
 *
 * <p>Provider data is written only while the instrument still has the key it was fetched for ({@code where exists (...
 * id = ? and symbol = ?)}, or {@code isin} for providers keyed by ISIN): prices of a listing the user has just replaced
 * are dropped. The guard locks the instrument row {@code for share}: an edit in progress (which holds the row
 * {@code for update}, see {@code InstrumentRepository.findByIdForUpdate}) makes it wait, and it then re-checks the key
 * on the committed row. A concurrent delete can still make an insert fail with a foreign-key violation: callers save
 * one instrument per transaction and handle that failure per instrument.
 *
 * <p>Provider closes are stored with source {@code PROVIDER} and never overwrite a {@code MANUAL} or {@code SHEET}
 * close (see {@link PriceSource}); imported closes go through {@link #upsertImportedCloses}.
 */
@Repository
public class MarketDataUpserts {

    /** The instrument column a provider key is checked against. */
    public enum KeyColumn {
        SYMBOL("symbol"),
        ISIN("isin");

        private final String upsertQuote;
        private final String upsertDaily;
        private final String markHistoryLoaded;

        KeyColumn(String column) {
            // A quote older than the stored one (a slow refresh finishing after a newer one) never replaces it.
            upsertQuote = """
                    insert into instrument_quote
                        (instrument_id, price, currency, previous_close, quoted_at, fetched_at, source)
                    select cast(? as bigint), cast(? as numeric), cast(? as varchar), cast(? as numeric),
                           cast(? as timestamptz), cast(? as timestamptz), cast(? as varchar)
                    where exists (select 1 from instrument where id = ? and %s = ? for share)
                    on conflict (instrument_id) do update set
                        price = excluded.price, currency = excluded.currency, previous_close = excluded.previous_close,
                        quoted_at = excluded.quoted_at, fetched_at = excluded.fetched_at, source = excluded.source
                    where instrument_quote.quoted_at <= excluded.quoted_at""".formatted(column);
            upsertDaily = """
                    insert into instrument_price_daily (instrument_id, price_date, close, currency)
                    select cast(? as bigint), cast(? as date), cast(? as numeric), cast(? as varchar)
                    where exists (select 1 from instrument where id = ? and %s = ? for share)
                    on conflict (instrument_id, price_date) do update set
                        close = excluded.close, currency = excluded.currency
                    where instrument_price_daily.source = 'PROVIDER'""".formatted(column);
            markHistoryLoaded = "update instrument set history_loaded_at = ? where id = ? and %s = ?".formatted(column);
        }
    }

    private static final String UPSERT_IMPORTED_CLOSE = """
            insert into instrument_price_daily (instrument_id, price_date, close, currency, source)
            values (?, ?, ?, ?, ?)
            on conflict (instrument_id, price_date) do update set
                close = excluded.close, currency = excluded.currency, source = excluded.source
            where instrument_price_daily.source in (%s)""";

    private static final String UPSERT_FX = """
            insert into fx_rate (rate_date, currency, rate) values (?, ?, ?)
            on conflict (rate_date, currency) do update set rate = excluded.rate""";

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbc;

    public MarketDataUpserts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the quote if the instrument still has key {@code keyValue} and the stored quote is not newer. Returns
     * whether it was written.
     */
    public boolean upsertQuote(InstrumentQuote q, KeyColumn key, String keyValue) {
        return jdbc.update(
                        key.upsertQuote,
                        q.getInstrumentId(),
                        q.getPrice(),
                        q.getCurrency(),
                        q.getPreviousClose(),
                        q.getQuotedAt().atOffset(ZoneOffset.UTC),
                        q.getFetchedAt().atOffset(ZoneOffset.UTC),
                        q.getSource(),
                        q.getInstrumentId(),
                        keyValue)
                > 0;
    }

    /** Stores daily prices of instruments that still have key {@code keyValue} (all prices must share it). */
    public void upsertDailyPrices(Collection<InstrumentPriceDaily> prices, KeyColumn key, String keyValue) {
        jdbc.batchUpdate(key.upsertDaily, prices, BATCH_SIZE, (ps, p) -> {
            ps.setLong(1, p.getInstrumentId());
            ps.setObject(2, p.getPriceDate());
            ps.setBigDecimal(3, p.getClose());
            ps.setString(4, p.getCurrency());
            ps.setLong(5, p.getInstrumentId());
            ps.setString(6, keyValue);
        });
    }

    /**
     * Stores imported closes (each with its own {@code MANUAL} or {@code SHEET} source), replacing an existing close
     * only when its source is in {@code replaceable}. Callers check the dates: imports never write today's close.
     */
    public void upsertImportedCloses(Collection<InstrumentPriceDaily> closes, Set<PriceSource> replaceable) {
        if (closes.isEmpty()) {
            return;
        }
        if (replaceable.isEmpty()) {
            throw new IllegalStateException("At least one replaceable source is needed");
        }
        // Enum names only, so the list is safe to inline.
        String sql = UPSERT_IMPORTED_CLOSE.formatted(replaceable.stream()
                .map(source -> "'" + source.name() + "'")
                .sorted()
                .collect(Collectors.joining(", ")));
        jdbc.batchUpdate(sql, closes, BATCH_SIZE, (ps, p) -> {
            ps.setLong(1, p.getInstrumentId());
            ps.setObject(2, p.getPriceDate());
            ps.setBigDecimal(3, p.getClose());
            ps.setString(4, p.getCurrency());
            ps.setString(5, p.getSource().name());
        });
    }

    /** Records that the history of {@code keyValue} is loaded; false if the instrument no longer has that key. */
    public boolean markHistoryLoaded(Long instrumentId, KeyColumn key, String keyValue, Instant at) {
        return jdbc.update(key.markHistoryLoaded, at.atOffset(ZoneOffset.UTC), instrumentId, keyValue) > 0;
    }

    public void upsertFxRates(Collection<FxRate> rates) {
        jdbc.batchUpdate(UPSERT_FX, rates, BATCH_SIZE, (ps, r) -> {
            ps.setObject(1, r.getRateDate());
            ps.setString(2, r.getCurrency());
            ps.setBigDecimal(3, r.getRate());
        });
    }
}
