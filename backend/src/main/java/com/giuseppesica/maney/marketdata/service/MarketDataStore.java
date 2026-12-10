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
    public List<Long> instrumentsWithoutPriceHistory() {
        return instruments.findIdsWithoutPriceHistory();
    }

    /**
     * Stores each instrument's latest quote and, as that day's close so far, its daily price on the quote's date in
     * {@code marketZone}.
     */
    public void saveQuotes(Map<Long, Quote> quotes, String source, Instant fetchedAt, ZoneId marketZone) {
        quotes.forEach((instrumentId, quote) -> {
            InstrumentQuote row = new InstrumentQuote(instrumentId);
            row.setPrice(quote.price());
            row.setCurrency(quote.currency());
            row.setPreviousClose(quote.previousClose());
            row.setQuotedAt(quote.quotedAt());
            row.setFetchedAt(fetchedAt);
            row.setSource(source);
            upserts.upsertQuote(row);
        });
        upserts.upsertDailyPrices(quotes.entrySet().stream()
                .map(e -> new InstrumentPriceDaily(
                        e.getKey(),
                        e.getValue().quotedAt().atZone(marketZone).toLocalDate(),
                        e.getValue().price(),
                        e.getValue().currency()))
                .toList());
    }

    public void saveHistory(Long instrumentId, List<DailyClose> closes) {
        upserts.upsertDailyPrices(closes.stream()
                .map(c -> new InstrumentPriceDaily(instrumentId, c.date(), c.close(), c.currency()))
                .toList());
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
