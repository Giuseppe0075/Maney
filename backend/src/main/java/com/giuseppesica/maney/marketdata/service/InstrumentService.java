package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceSummary;
import com.giuseppesica.maney.marketdata.dto.InstrumentRequest;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.dto.QuoteResponse;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntradayRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The instrument catalog. Instruments are global reference data shared by all users (not user-scoped); any logged-in
 * user may manage them.
 */
@Service
@Transactional
public class InstrumentService {

    public static final BigDecimal DEFAULT_TAX_RATE = new BigDecimal("0.26");
    private static final Pattern SYMBOL = Pattern.compile(InstrumentRequest.SYMBOL_PATTERN);

    private final InstrumentRepository instruments;
    private final InstrumentQuoteRepository quotes;
    private final InstrumentQuoteIntradayRepository intradayQuotes;
    private final InstrumentPriceDailyRepository dailyPrices;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<PriceProvider> priceProvider;
    private final PriceKey configuredKey;

    public InstrumentService(
            InstrumentRepository instruments,
            InstrumentQuoteRepository quotes,
            InstrumentQuoteIntradayRepository intradayQuotes,
            InstrumentPriceDailyRepository dailyPrices,
            ApplicationEventPublisher events,
            ObjectProvider<PriceProvider> priceProvider,
            ManeyProperties properties) {
        this.instruments = instruments;
        this.quotes = quotes;
        this.intradayQuotes = intradayQuotes;
        this.dailyPrices = dailyPrices;
        this.events = events;
        this.priceProvider = priceProvider;
        this.configuredKey = MarketDataConfig.keyOf(properties.marketData().priceProvider());
    }

    /** What prices are keyed by: the provider in use, or the configured one when market data is off. */
    private PriceKey priceKey() {
        PriceProvider provider = priceProvider.getIfAvailable();
        return provider != null ? provider.key() : configuredKey;
    }

    @Transactional(readOnly = true)
    public List<InstrumentResponse> list() {
        List<Instrument> all = instruments.findAllByOrderByNameAsc();
        Map<Long, InstrumentQuote> quoteById =
                quotes.findByInstrumentIdIn(all.stream().map(Instrument::getId).toList()).stream()
                        .collect(Collectors.toMap(InstrumentQuote::getInstrumentId, Function.identity()));
        return all.stream().map(i -> toResponse(i, quoteById.get(i.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public InstrumentResponse get(Long id) {
        Instrument instrument = find(id);
        return toResponse(instrument, quotes.findById(id).orElse(null));
    }

    /**
     * 409 if the ISIN exists. The quote and price history are loaded in the background after commit, and so are the
     * countries and sectors of an equity or bond fund (from justETF, by ISIN).
     */
    public InstrumentResponse create(InstrumentRequest request) {
        String isin = normalizeIsin(request.isin());
        if (instruments.existsByIsin(isin)) {
            throw new ConflictException(
                    ErrorCode.DUPLICATE_ISIN, "An instrument with ISIN " + isin + " already exists");
        }
        Instrument instrument = new Instrument(
                isin,
                request.name().trim(),
                request.currency(),
                request.assetClass(),
                request.taxRate() == null ? DEFAULT_TAX_RATE : request.taxRate());
        if (request.taxTreatment() != null) {
            instrument.setTaxTreatment(request.taxTreatment());
        }
        instrument.setSymbol(symbol(request.symbol()));
        instrument.setExchange(blankToNull(request.exchange()));
        Instrument saved = instruments.save(instrument);
        if (priceKey().of(saved) != null) {
            events.publishEvent(new InstrumentPricesNeededEvent(saved.getId()));
        }
        if (ExposureService.readByIsin(saved.getAssetClass())) {
            events.publishEvent(new InstrumentExposureNeededEvent(saved.getId()));
        }
        return toResponse(saved, null);
    }

    /**
     * Same body as create; the ISIN must stay the same (400 otherwise). When prices are keyed by symbol, a new symbol
     * discards the old quote and price history (they belong to another listing) and loads them again in the background;
     * when they are keyed by ISIN the symbol is informational and changing it keeps the prices. Imported closes
     * ({@code MANUAL}/{@code SHEET}) are kept either way.
     */
    public InstrumentResponse update(Long id, InstrumentRequest request) {
        // Locked: a refresh saving prices for the old symbol waits for this edit, then finds the symbol changed.
        Instrument instrument =
                instruments.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Instrument not found"));
        if (!instrument.getIsin().equals(normalizeIsin(request.isin()))) {
            throw new BadRequestException("The ISIN of an instrument cannot be changed");
        }
        String symbol = symbol(request.symbol());
        boolean symbolChanged = priceKey() == PriceKey.SYMBOL && !Objects.equals(symbol, instrument.getSymbol());
        instrument.setName(request.name().trim());
        instrument.setSymbol(symbol);
        instrument.setExchange(blankToNull(request.exchange()));
        instrument.setCurrency(request.currency());
        if (instrument.getAssetClass() != request.assetClass()) {
            // Sectors are read for equity funds only, and justETF by ISIN for equity and bond funds only: read the
            // linked page, or justETF, again on the next list or report.
            instrument.setExposureFetchedAt(null);
        }
        instrument.setAssetClass(request.assetClass());
        instrument.setTaxRate(request.taxRate() == null ? DEFAULT_TAX_RATE : request.taxRate());
        if (request.taxTreatment() != null) {
            instrument.setTaxTreatment(request.taxTreatment());
        }
        if (symbolChanged) {
            instrument.setHistoryLoadedAt(null);
            quotes.deleteById(id);
            intradayQuotes.deleteByInstrumentId(id);
            dailyPrices.deleteProviderClosesByInstrumentId(id);
            if (symbol != null) {
                events.publishEvent(new InstrumentPricesNeededEvent(id));
            }
            return toResponse(instrument, null);
        }
        return toResponse(instrument, quotes.findById(id).orElse(null));
    }

    /** 409 if any user's trade uses it; its quote and price history go with it. */
    public void delete(Long id) {
        Instrument instrument = find(id);
        long trades = instruments.countTrades(id);
        if (trades > 0) {
            throw new ConflictException(
                    ErrorCode.INSTRUMENT_IN_USE, "The instrument is used by " + trades + " trade(s)");
        }
        instruments.delete(instrument);
    }

    private Instrument find(Long id) {
        return instruments.findById(id).orElseThrow(() -> new NotFoundException("Instrument not found"));
    }

    private static String normalizeIsin(String isin) {
        return isin.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * The request's symbol, or null. Rechecked here (not only by Bean Validation) because the importer calls
     * {@link #create} directly; symbols end up in log lines.
     */
    private static String symbol(String value) {
        String symbol = blankToNull(value);
        if (symbol != null && !SYMBOL.matcher(symbol).matches()) {
            throw new BadRequestException("Invalid symbol: it may contain only letters, digits and . ^ = _ -");
        }
        return symbol;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static InstrumentResponse toResponse(Instrument i, InstrumentQuote q) {
        return new InstrumentResponse(
                i.getId(),
                i.getIsin(),
                i.getName(),
                i.getSymbol(),
                i.getExchange(),
                i.getCurrency(),
                i.getAssetClass(),
                i.getTaxRate().stripTrailingZeros(),
                i.getTaxTreatment(),
                q == null
                        ? null
                        : new QuoteResponse(
                                PriceService.displayPrice(q.getPrice()),
                                q.getCurrency(),
                                PriceService.displayPrice(q.getPreviousClose()),
                                q.getQuotedAt(),
                                q.getFetchedAt(),
                                q.getSource()),
                i.getExposureSourceIssuer() == null
                        ? null
                        : new ExposureSourceSummary(i.getExposureSourceIssuer(), i.getExposureFetchError()));
    }
}
