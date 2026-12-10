package com.giuseppesica.maney.marketdata.model;

import java.time.ZoneOffset;
import java.util.Collection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Insert-or-update of provider data in batches, with Postgres {@code on conflict}. Safe against concurrent refreshes
 * of the same instrument, and a row for an instrument deleted meanwhile is silently dropped instead of failing.
 */
@Repository
public class MarketDataUpserts {

    private static final String UPSERT_QUOTE = """
            insert into instrument_quote (instrument_id, price, currency, previous_close, quoted_at, fetched_at, source)
            select cast(? as bigint), cast(? as numeric), cast(? as varchar), cast(? as numeric),
                   cast(? as timestamptz), cast(? as timestamptz), cast(? as varchar)
            where exists (select 1 from instrument where id = ?)
            on conflict (instrument_id) do update set
                price = excluded.price, currency = excluded.currency, previous_close = excluded.previous_close,
                quoted_at = excluded.quoted_at, fetched_at = excluded.fetched_at, source = excluded.source""";

    private static final String UPSERT_DAILY = """
            insert into instrument_price_daily (instrument_id, price_date, close, currency)
            select cast(? as bigint), cast(? as date), cast(? as numeric), cast(? as varchar)
            where exists (select 1 from instrument where id = ?)
            on conflict (instrument_id, price_date) do update set close = excluded.close, currency = excluded.currency""";

    private static final String UPSERT_FX = """
            insert into fx_rate (rate_date, currency, rate) values (?, ?, ?)
            on conflict (rate_date, currency) do update set rate = excluded.rate""";

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbc;

    public MarketDataUpserts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsertQuote(InstrumentQuote q) {
        jdbc.update(
                UPSERT_QUOTE,
                q.getInstrumentId(),
                q.getPrice(),
                q.getCurrency(),
                q.getPreviousClose(),
                q.getQuotedAt().atOffset(ZoneOffset.UTC),
                q.getFetchedAt().atOffset(ZoneOffset.UTC),
                q.getSource(),
                q.getInstrumentId());
    }

    public void upsertDailyPrices(Collection<InstrumentPriceDaily> prices) {
        jdbc.batchUpdate(UPSERT_DAILY, prices, BATCH_SIZE, (ps, p) -> {
            ps.setLong(1, p.getInstrumentId());
            ps.setObject(2, p.getPriceDate());
            ps.setBigDecimal(3, p.getClose());
            ps.setString(4, p.getCurrency());
            ps.setLong(5, p.getInstrumentId());
        });
    }

    public void upsertFxRates(Collection<FxRate> rates) {
        jdbc.batchUpdate(UPSERT_FX, rates, BATCH_SIZE, (ps, r) -> {
            ps.setObject(1, r.getRateDate());
            ps.setString(2, r.getCurrency());
            ps.setBigDecimal(3, r.getRate());
        });
    }
}
