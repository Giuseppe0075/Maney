package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts;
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
 * Database side of the refresh jobs, kept apart from {@link MarketDataService} so that each read or write is a short
 * transaction and no transaction is open while the providers are called.
 */
@Service
@Transactional
public class MarketDataStore {

    private final InstrumentRepository instruments;
    private final FxRateRepository fxRates;
    private final MarketDataUpserts upserts;

    public MarketDataStore(InstrumentRepository instruments, FxRateRepository fxRates, MarketDataUpserts upserts) {
        this.instruments = instruments;
        this.fxRates = fxRates;
        this.upserts = upserts;
    }

    /** Symbol by instrument id, for every instrument that has one. */
    @Transactional(readOnly = true)
    public Map<Long, String> symbols() {
        Map<Long, String> symbols = new LinkedHashMap<>();
        instruments.findBySymbolIsNotNull().forEach(i -> symbols.put(i.getId(), i.getSymbol()));
        return symbols;
    }

    /** The instrument's symbol; 404 if it does not exist, 400 if it has no symbol. */
    @Transactional(readOnly = true)
    public String symbol(Long instrumentId) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        if (instrument.getSymbol() == null) {
            throw new BadRequestException("The instrument has no symbol: set one to get prices");
        }
        return instrument.getSymbol();
    }

    @Transactional(readOnly = true)
    public List<Long> instrumentsNeedingHistory() {
        return instruments.findIdsNeedingHistory();
    }

    /**
     * Stores one instrument's latest quote and, as that day's close so far, its daily price on the quote's date in
     * {@code marketZone}. Nothing is written if the instrument no longer has {@code symbol} (the one the quote was
     * fetched for) or already has a newer quote. Returns whether the quote was written.
     */
    public boolean saveQuote(
            Long instrumentId, String symbol, Quote quote, String source, Instant fetchedAt, ZoneId marketZone) {
        InstrumentQuote row = new InstrumentQuote(instrumentId);
        row.setPrice(quote.price());
        row.setCurrency(quote.currency());
        row.setPreviousClose(quote.previousClose());
        row.setQuotedAt(quote.quotedAt());
        row.setFetchedAt(fetchedAt);
        row.setSource(source);
        if (!upserts.upsertQuote(row, symbol)) {
            return false;
        }
        upserts.upsertDailyPrices(
                List.of(new InstrumentPriceDaily(
                        instrumentId,
                        quote.quotedAt().atZone(marketZone).toLocalDate(),
                        quote.price(),
                        quote.currency())),
                symbol);
        return true;
    }

    /**
     * Stores the daily closes of {@code symbol} and marks the history loaded, only if the instrument still has that
     * symbol. Returns whether it did.
     */
    public boolean saveHistory(Long instrumentId, String symbol, List<DailyClose> closes, Instant loadedAt) {
        upserts.upsertDailyPrices(
                closes.stream()
                        .map(c -> new InstrumentPriceDaily(instrumentId, c.date(), c.close(), c.currency()))
                        .toList(),
                symbol);
        return upserts.markHistoryLoaded(instrumentId, symbol, loadedAt);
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
}
