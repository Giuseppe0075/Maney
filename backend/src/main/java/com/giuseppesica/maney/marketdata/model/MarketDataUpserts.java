package com.giuseppesica.maney.marketdata.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Insert-or-update of provider data with Postgres {@code on conflict}, so concurrent refreshes of the same instrument
 * do not fail on the primary key.
 *
 * <p>Provider data is written only while the instrument still has the symbol it was fetched for: the guard
 * {@code where exists (... id = ? and symbol = ?)} drops prices of a listing the user has just replaced. The guard sees
 * committed rows only, so an instrument deleted concurrently (delete not yet committed) can still make the insert fail
 * with a foreign-key violation; callers save one instrument per transaction and handle that failure per instrument.
 */
@Repository
public class MarketDataUpserts {

    // A quote older than the stored one (e.g. a slow refresh finishing after a newer one) never replaces it.
    private static final String UPSERT_QUOTE = """
            insert into instrument_quote (instrument_id, price, currency, previous_close, quoted_at, fetched_at, source)
            select cast(? as bigint), cast(? as numeric), cast(? as varchar), cast(? as numeric),
                   cast(? as timestamptz), cast(? as timestamptz), cast(? as varchar)
            where exists (select 1 from instrument where id = ? and symbol = ?)
            on conflict (instrument_id) do update set
                price = excluded.price, currency = excluded.currency, previous_close = excluded.previous_close,
                quoted_at = excluded.quoted_at, fetched_at = excluded.fetched_at, source = excluded.source
            where instrument_quote.quoted_at <= excluded.quoted_at""";

    private static final String UPSERT_DAILY = """
            insert into instrument_price_daily (instrument_id, price_date, close, currency)
            select cast(? as bigint), cast(? as date), cast(? as numeric), cast(? as varchar)
            where exists (select 1 from instrument where id = ? and symbol = ?)
            on conflict (instrument_id, price_date) do update set close = excluded.close, currency = excluded.currency""";

    private static final String MARK_HISTORY_LOADED =
            "update instrument set history_loaded_at = ? where id = ? and symbol = ?";

    private static final String UPSERT_FX = """
            insert into fx_rate (rate_date, currency, rate) values (?, ?, ?)
            on conflict (rate_date, currency) do update set rate = excluded.rate""";

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbc;

    public MarketDataUpserts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the quote if the instrument still has {@code symbol} and the stored quote is not newer. Returns whether it
     * was written.
     */
    public boolean upsertQuote(InstrumentQuote q, String symbol) {
        return jdbc.update(
                        UPSERT_QUOTE,
                        q.getInstrumentId(),
                        q.getPrice(),
                        q.getCurrency(),
                        q.getPreviousClose(),
                        q.getQuotedAt().atOffset(ZoneOffset.UTC),
                        q.getFetchedAt().atOffset(ZoneOffset.UTC),
                        q.getSource(),
                        q.getInstrumentId(),
                        symbol)
                > 0;
    }

    /** Stores daily prices of instruments that still have {@code symbol} (all prices must share it). */
    public void upsertDailyPrices(Collection<InstrumentPriceDaily> prices, String symbol) {
        jdbc.batchUpdate(UPSERT_DAILY, prices, BATCH_SIZE, (ps, p) -> {
            ps.setLong(1, p.getInstrumentId());
            ps.setObject(2, p.getPriceDate());
            ps.setBigDecimal(3, p.getClose());
            ps.setString(4, p.getCurrency());
            ps.setLong(5, p.getInstrumentId());
            ps.setString(6, symbol);
        });
    }

    /** Records that the history of {@code symbol} is loaded; false if the instrument no longer has that symbol. */
    public boolean markHistoryLoaded(Long instrumentId, String symbol, Instant at) {
        return jdbc.update(MARK_HISTORY_LOADED, at.atOffset(ZoneOffset.UTC), instrumentId, symbol) > 0;
    }

    public void upsertFxRates(Collection<FxRate> rates) {
        jdbc.batchUpdate(UPSERT_FX, rates, BATCH_SIZE, (ps, r) -> {
            ps.setObject(1, r.getRateDate());
            ps.setString(2, r.getCurrency());
            ps.setBigDecimal(3, r.getRate());
        });
    }
}
