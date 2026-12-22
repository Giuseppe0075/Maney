package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceSummary;
import com.giuseppesica.maney.marketdata.dto.InstrumentRequest;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.dto.InstrumentTaxRequest;
import com.giuseppesica.maney.marketdata.dto.QuoteResponse;
import com.giuseppesica.maney.marketdata.dto.TickerMatchResponse;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import com.giuseppesica.maney.marketdata.model.UserInstrument;
import com.giuseppesica.maney.marketdata.model.UserInstrumentRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The user's instruments (docs/shared-instruments.md). Instruments are shared, one per ISIN, and only the server writes
 * them; a user adds one by ISIN (linking the existing row, or resolving a new one), and decides only its tax rate and
 * treatment. Every read and change goes through the user's {@link UserInstrument} link: "not in your list" is 404.
 */
@Service
public class InstrumentService {

    static final int MAX_TICKER_MATCHES = 5;
    private static final Pattern TICKER = Pattern.compile("[A-Z0-9][A-Z0-9.^-]{0,19}");

    public static final BigDecimal DEFAULT_TAX_RATE = new BigDecimal("0.26");

    private static final Logger log = LoggerFactory.getLogger(InstrumentService.class);

    private final UserInstrumentRepository links;
    private final InstrumentQuoteRepository quotes;
    private final InstrumentCatalog catalog;
    private final ObjectProvider<IsinResolver> resolver;
    private final ObjectProvider<SecuritySearch> securitySearch;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public InstrumentService(
            UserInstrumentRepository links,
            InstrumentQuoteRepository quotes,
            InstrumentCatalog catalog,
            ObjectProvider<IsinResolver> resolver,
            ObjectProvider<SecuritySearch> securitySearch,
            ApplicationEventPublisher events,
            Clock clock) {
        this.links = links;
        this.quotes = quotes;
        this.catalog = catalog;
        this.resolver = resolver;
        this.securitySearch = securitySearch;
        this.events = events;
        this.clock = clock;
    }

    /** The user's instruments, by name. */
    @Transactional(readOnly = true)
    public List<InstrumentResponse> list(Long userId) {
        List<UserInstrument> linked = links.findAllByUserId(userId);
        Map<Long, InstrumentQuote> quoteById =
                quotes
                        .findByInstrumentIdIn(linked.stream()
                                .map(l -> l.getInstrument().getId())
                                .toList())
                        .stream()
                        .collect(Collectors.toMap(InstrumentQuote::getInstrumentId, Function.identity()));
        return linked.stream()
                .map(l -> toResponse(l, quoteById.get(l.getInstrument().getId())))
                .toList();
    }

    /**
     * The shares and funds whose ticker is {@code ticker} (at most {@value #MAX_TICKER_MATCHES}), to add one by its ISIN;
     * empty when there are none. 400 for something that is no ticker, 503 {@code MARKET_DATA_UNAVAILABLE} if the search
     * cannot be reached (or market data is off). Not transactional: the search is called with no transaction open.
     */
    public List<TickerMatchResponse> findByTicker(Long userId, String ticker) {
        String wanted = ticker == null ? "" : ticker.trim().toUpperCase(Locale.ROOT);
        if (!TICKER.matcher(wanted).matches()) {
            throw new BadRequestException(ErrorCode.VALIDATION, "Not a ticker: use letters, digits, dots and dashes");
        }
        SecuritySearch search = securitySearch.getIfAvailable();
        if (search == null) {
            throw new ServiceUnavailableException(
                    ErrorCode.MARKET_DATA_UNAVAILABLE, "Market data is disabled: tickers cannot be looked up");
        }
        List<SecuritySearch.Security> hits;
        try {
            hits = SecuritySearch.withTicker(wanted, search.search(wanted));
        } catch (MarketDataUnavailableException e) {
            log.warn("Ticker {} not looked up: {}", wanted, e.getMessage());
            throw new ServiceUnavailableException(
                    ErrorCode.MARKET_DATA_UNAVAILABLE, "The market data sources cannot be reached, try again later");
        }
        Set<String> mine = Set.copyOf(links.findIsinsByUserId(userId));
        return hits.stream()
                .limit(MAX_TICKER_MATCHES)
                .map(s -> new TickerMatchResponse(
                        s.isin(),
                        s.name(),
                        s.kind().name(),
                        wanted.equalsIgnoreCase(s.ticker()) ? s.ticker() : s.localTicker(),
                        mine.contains(s.isin())))
                .toList();
    }

    /** 404 if the instrument is not in the user's list. */
    @Transactional(readOnly = true)
    public InstrumentResponse get(Long userId, Long instrumentId) {
        UserInstrument link = find(userId, instrumentId);
        return toResponse(link, quotes.findById(instrumentId).orElse(null));
    }

    /**
     * Adds the instrument with this ISIN to the user's list. An instrument already in Maney is only linked (its data is
     * untouched); a new one is resolved now from its ISIN, saved and linked, and its prices, history and breakdowns are
     * loaded in the background. 409 {@code DUPLICATE_ISIN} if it is already in the list, 404
     * {@code INSTRUMENT_NOT_FOUND} if no source knows the ISIN, 503 {@code MARKET_DATA_UNAVAILABLE} if the sources
     * cannot be reached (or market data is off). Not transactional: the resolver is called with no transaction open.
     */
    public InstrumentResponse add(Long userId, InstrumentRequest request) {
        Long instrumentId = instrumentIdFor(normalizeIsin(request.isin()));
        UserInstrument link;
        try {
            link = catalog.link(userId, instrumentId, request.taxRate(), request.taxTreatment());
        } catch (DataIntegrityViolationException e) {
            // The same user adding it twice at once.
            throw new ConflictException(ErrorCode.DUPLICATE_ISIN, "The instrument is already in your instruments");
        }
        return toResponse(link, quotes.findById(instrumentId).orElse(null));
    }

    /**
     * The id of the instrument with this ISIN, resolving and saving it first when Maney does not have it yet (see
     * {@link #add}); it is not linked to anyone. Not transactional: call it outside any transaction.
     *
     * @throws NotFoundException with {@code INSTRUMENT_NOT_FOUND} if no source knows the ISIN
     * @throws ServiceUnavailableException with {@code MARKET_DATA_UNAVAILABLE} if the sources cannot be reached
     */
    public Long instrumentIdFor(String isin) {
        Optional<Long> existing = catalog.findIdByIsin(isin);
        if (existing.isPresent()) {
            return existing.get();
        }
        IsinResolver isinResolver = resolver.getIfAvailable();
        if (isinResolver == null) {
            throw new ServiceUnavailableException(
                    ErrorCode.MARKET_DATA_UNAVAILABLE, "Market data is disabled: new instruments cannot be looked up");
        }
        ResolvedInstrument resolved;
        try {
            resolved = isinResolver
                    .resolve(isin)
                    .orElseThrow(() -> new NotFoundException(
                            ErrorCode.INSTRUMENT_NOT_FOUND, "No instrument with ISIN " + isin + " was found"));
        } catch (MarketDataUnavailableException e) {
            log.warn("ISIN {} not resolved: {}", isin, e.getMessage());
            throw new ServiceUnavailableException(
                    ErrorCode.MARKET_DATA_UNAVAILABLE, "The market data sources cannot be reached, try again later");
        }
        try {
            return catalog.create(isin, resolved, clock.instant());
        } catch (DataIntegrityViolationException e) {
            // Saved meanwhile by another request: that one is the instrument.
            return catalog.findIdByIsin(isin).orElseThrow(() -> e);
        }
    }

    /**
     * Links the instrument to the user unless it is in their list already, with {@code taxRate} (null: the default) and
     * the product's usual treatment; joins the caller's transaction. Returns whether it was linked now.
     */
    @Transactional
    public boolean linkIfAbsent(Long userId, Long instrumentId, BigDecimal taxRate) {
        return catalog.linkIfAbsent(userId, instrumentId, taxRate);
    }

    /** Changes the user's tax settings of an instrument in their list; 404 if it is not in the list. */
    @Transactional
    public InstrumentResponse update(Long userId, Long instrumentId, InstrumentTaxRequest request) {
        UserInstrument link = find(userId, instrumentId);
        link.setTaxRate(request.taxRate());
        link.setTaxTreatment(request.taxTreatment());
        return toResponse(link, quotes.findById(instrumentId).orElse(null));
    }

    /**
     * Removes the instrument from the user's list, with what other packages keep about it for the user (an allocation
     * target, see {@link InstrumentRemovedEvent}); the shared instrument and its data stay. 404 if it is not in the
     * list, 409 {@code INSTRUMENT_IN_USE} if the user has trades in it. Under the user's trade lock of the instrument,
     * so a concurrent trade either commits first (and is counted) or finds the link gone.
     */
    @Transactional
    public void remove(Long userId, Long instrumentId) {
        links.lockTrades(userId.intValue(), instrumentId.intValue());
        UserInstrument link = find(userId, instrumentId);
        long trades = links.countTrades(userId, instrumentId);
        if (trades > 0) {
            throw new ConflictException(
                    ErrorCode.INSTRUMENT_IN_USE, "The instrument is used by " + trades + " of your trades");
        }
        links.delete(link);
        events.publishEvent(new InstrumentRemovedEvent(userId, instrumentId));
    }

    /**
     * The user's tax settings of {@code instrumentIds}; an instrument not in the list (none, as trades need the link)
     * gets the default rate and the product's usual treatment.
     */
    @Transactional(readOnly = true)
    public Map<Long, InstrumentTax> taxes(Long userId, Collection<Long> instrumentIds, Map<Long, Instrument> byId) {
        Map<Long, InstrumentTax> taxes = new HashMap<>();
        if (instrumentIds.isEmpty()) {
            return taxes;
        }
        for (UserInstrument link : links.findByUserIdAndInstrumentIdIn(userId, instrumentIds)) {
            taxes.put(link.getInstrument().getId(), new InstrumentTax(link.getTaxRate(), link.getTaxTreatment()));
        }
        for (Long id : instrumentIds) {
            Instrument instrument = byId.get(id);
            if (!taxes.containsKey(id) && instrument != null) {
                taxes.put(
                        id,
                        new InstrumentTax(
                                DEFAULT_TAX_RATE,
                                TaxTreatment.defaultFor(instrument.getProductType(), instrument.getAssetClass())));
            }
        }
        return taxes;
    }

    private UserInstrument find(Long userId, Long instrumentId) {
        return links.findByUserIdAndInstrumentId(userId, instrumentId)
                .orElseThrow(() -> new NotFoundException("Instrument not found"));
    }

    static String normalizeIsin(String isin) {
        return isin.trim().toUpperCase(Locale.ROOT);
    }

    /** Pending while the listing is not resolved, or the history (of an instrument the provider prices) not loaded. */
    private boolean pending(Instrument i) {
        return i.getListingResolvedAt() == null
                || (i.getHistoryLoadedAt() == null
                        && catalog.providesHistory()
                        && catalog.priceKey().of(i) != null);
    }

    private InstrumentResponse toResponse(UserInstrument link, InstrumentQuote q) {
        Instrument i = link.getInstrument();
        return new InstrumentResponse(
                i.getId(),
                i.getIsin(),
                i.getName(),
                i.getSymbol(),
                i.getExchange(),
                i.getCurrency(),
                i.getAssetClass(),
                i.getProductType(),
                link.getTaxRate().stripTrailingZeros(),
                link.getTaxTreatment(),
                pending(i),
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
