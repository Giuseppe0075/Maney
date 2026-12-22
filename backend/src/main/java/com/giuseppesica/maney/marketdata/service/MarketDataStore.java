package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntradayRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts.KeyColumn;
import com.giuseppesica.maney.marketdata.model.PriceSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Database side of the refreshes, kept apart from {@link MarketDataService} so that each read or write is a short
 * transaction and no transaction is open while the providers are called.
 */
@Service
@Transactional
public class MarketDataStore {

    /**
     * How long the quotes of the value chart are kept. No source gives past ones, so they are kept well past the month
     * the chart uses.
     */
    public static final Duration INTRADAY_RETENTION = Duration.ofDays(100);

    private final InstrumentRepository instruments;
    private final InstrumentQuoteRepository quotes;
    private final InstrumentQuoteIntradayRepository intradayQuotes;
    private final InstrumentPriceDailyRepository dailyPrices;
    private final FxRateRepository fxRates;
    private final MarketDataUpserts upserts;

    public MarketDataStore(
            InstrumentRepository instruments,
            InstrumentQuoteRepository quotes,
            InstrumentQuoteIntradayRepository intradayQuotes,
            InstrumentPriceDailyRepository dailyPrices,
            FxRateRepository fxRates,
            MarketDataUpserts upserts) {
        this.instruments = instruments;
        this.quotes = quotes;
        this.intradayQuotes = intradayQuotes;
        this.dailyPrices = dailyPrices;
        this.fxRates = fxRates;
        this.upserts = upserts;
    }

    /** Provider key (symbol or ISIN), currency and symbol by instrument id, for every instrument that has a key. */
    @Transactional(readOnly = true)
    public Map<Long, PriceTarget> targets(PriceKey key) {
        List<Instrument> priced = key == PriceKey.SYMBOL ? instruments.findBySymbolIsNotNull() : instruments.findAll();
        Map<Long, PriceTarget> targets = new LinkedHashMap<>();
        priced.forEach(i -> targets.put(i.getId(), new PriceTarget(key.of(i), i.getCurrency(), i.getSymbol())));
        return targets;
    }

    /**
     * The instrument's provider key, currency and symbol; 404 if it does not exist, 400 if it needs a symbol and has
     * none.
     */
    @Transactional(readOnly = true)
    public PriceTarget target(Long instrumentId, PriceKey key) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        String value = key.of(instrument);
        if (value == null) {
            throw new BadRequestException("The instrument has no symbol: set one to get prices");
        }
        return new PriceTarget(value, instrument.getCurrency(), instrument.getSymbol());
    }

    @Transactional(readOnly = true)
    public List<Long> instrumentsNeedingHistory(PriceKey key) {
        return key == PriceKey.SYMBOL
                ? instruments.findIdsWithSymbolNeedingHistory()
                : instruments.findIdsNeedingHistory();
    }

    @Transactional(readOnly = true)
    public Optional<Instant> newestQuoteFetch() {
        return quotes.newestFetch();
    }

    /**
     * Stores one instrument's latest quote and, as that day's close so far, its daily price on the quote's date in
     * {@code marketZone}; the closes of earlier days the provider caught up on are stored first. A quote without a
     * previous close gets the last stored close before that date if it is in the quote's currency (else none: a close
     * in another currency would make a meaningless day change). Nothing is written if the instrument no longer has
     * {@code keyValue} (the key the quote was fetched for); the quote and its day's price are not written if a newer
     * quote is stored. A written quote is also kept, once per {@code quotedAt}, among the intraday quotes of the
     * value chart. Returns whether the quote was written.
     */
    public boolean saveQuote(
            Long instrumentId,
            PriceKey key,
            String keyValue,
            Quote quote,
            String source,
            Instant fetchedAt,
            ZoneId marketZone) {
        LocalDate day = quote.quotedAt().atZone(marketZone).toLocalDate();
        KeyColumn column = column(key);
        List<InstrumentPriceDaily> earlier = quote.earlierCloses().stream()
                .filter(c -> c.date().isBefore(day))
                .map(c -> new InstrumentPriceDaily(instrumentId, c.date(), c.close(), c.currency()))
                .toList();
        upserts.upsertDailyPrices(earlier, column, keyValue);
        BigDecimal previousClose = quote.previousClose() != null
                ? quote.previousClose()
                : dailyPrices
                        .findFirstByInstrumentIdAndPriceDateLessThanOrderByPriceDateDesc(instrumentId, day)
                        .filter(close -> close.getCurrency().equals(quote.currency()))
                        .map(InstrumentPriceDaily::getClose)
                        .orElse(null);
        InstrumentQuote row = new InstrumentQuote(instrumentId);
        row.setPrice(quote.price());
        row.setCurrency(quote.currency());
        row.setPreviousClose(previousClose);
        row.setQuotedAt(quote.quotedAt());
        row.setFetchedAt(fetchedAt);
        row.setSource(quote.source() != null ? quote.source() : source);
        if (!upserts.upsertQuote(row, column, keyValue)) {
            return false;
        }
        upserts.insertIntradayQuote(row, column, keyValue);
        upserts.upsertDailyPrices(
                List.of(new InstrumentPriceDaily(instrumentId, day, quote.price(), quote.currency())),
                column,
                keyValue);
        return true;
    }

    /**
     * {@code PROVIDER} closes, as {@link #saveHistory(Long, PriceKey, String, List, PriceSource, Instant)}; returns
     * whether they were stored.
     */
    public boolean saveHistory(
            Long instrumentId, PriceKey key, String keyValue, List<DailyClose> closes, Instant loadedAt) {
        return saveHistory(instrumentId, key, keyValue, closes, PriceSource.PROVIDER, loadedAt)
                .isPresent();
    }

    /**
     * Stores the daily closes fetched for {@code keyValue} and marks the history loaded, only if the instrument still
     * has that key. {@code PROVIDER} closes are written like the live ones; {@code HISTORY} closes only on days with no
     * close. Returns the days that got a close from this history ({@code HISTORY}: only the new ones), oldest first, or
     * empty if the key changed meanwhile and nothing was stored.
     */
    public Optional<List<LocalDate>> saveHistory(
            Long instrumentId,
            PriceKey key,
            String keyValue,
            List<DailyClose> closes,
            PriceSource source,
            Instant loadedAt) {
        KeyColumn column = column(key);
        List<InstrumentPriceDaily> rows = closes.stream()
                .map(c -> new InstrumentPriceDaily(instrumentId, c.date(), c.close(), c.currency()))
                .toList();
        List<LocalDate> written;
        if (source == PriceSource.HISTORY) {
            written = upserts.insertHistoryCloses(instrumentId, rows, column, keyValue);
        } else {
            upserts.upsertDailyPrices(rows, column, keyValue);
            written = closes.stream().map(DailyClose::date).sorted().toList();
        }
        if (!upserts.markHistoryLoaded(instrumentId, column, keyValue, loadedAt)) {
            return Optional.empty();
        }
        return Optional.of(written);
    }

    /** Deletes the intraday quotes older than {@link #INTRADAY_RETENTION} before {@code now}; returns how many. */
    public int deleteOldIntradayQuotes(Instant now) {
        return intradayQuotes.deleteByQuotedAtBefore(now.minus(INTRADAY_RETENTION));
    }

    @Transactional(readOnly = true)
    public Optional<LocalDate> latestFxDate() {
        return fxRates.latestDate();
    }

    public void saveFxRates(List<ReferenceRate> rates) {
        upserts.upsertFxRates(rates.stream()
                .map(r -> new FxRate(r.date(), r.currency(), r.rate()))
                .toList());
    }

    private static KeyColumn column(PriceKey key) {
        return key == PriceKey.SYMBOL ? KeyColumn.SYMBOL : KeyColumn.ISIN;
    }
}
