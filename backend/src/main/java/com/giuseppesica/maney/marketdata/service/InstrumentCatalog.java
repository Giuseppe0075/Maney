package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntradayRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import com.giuseppesica.maney.marketdata.model.UserInstrument;
import com.giuseppesica.maney.marketdata.model.UserInstrumentRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database steps of adding and resolving instruments, each a short transaction, so that {@link InstrumentService}
 * and {@link InstrumentResolutionService} call the resolver (the network) with no transaction open.
 */
@Service
@Transactional
public class InstrumentCatalog {

    private final InstrumentRepository instruments;
    private final UserInstrumentRepository links;
    private final InstrumentQuoteRepository quotes;
    private final InstrumentQuoteIntradayRepository intradayQuotes;
    private final InstrumentPriceDailyRepository dailyPrices;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<PriceProvider> priceProvider;
    private final PriceKey configuredKey;

    public InstrumentCatalog(
            InstrumentRepository instruments,
            UserInstrumentRepository links,
            InstrumentQuoteRepository quotes,
            InstrumentQuoteIntradayRepository intradayQuotes,
            InstrumentPriceDailyRepository dailyPrices,
            ApplicationEventPublisher events,
            ObjectProvider<PriceProvider> priceProvider,
            ManeyProperties properties) {
        this.instruments = instruments;
        this.links = links;
        this.quotes = quotes;
        this.intradayQuotes = intradayQuotes;
        this.dailyPrices = dailyPrices;
        this.events = events;
        this.priceProvider = priceProvider;
        this.configuredKey = MarketDataConfig.keyOf(properties.marketData().priceProvider());
    }

    /** What prices are keyed by: the provider in use, or the configured one when market data is off. */
    PriceKey priceKey() {
        PriceProvider provider = priceProvider.getIfAvailable();
        return provider != null ? provider.key() : configuredKey;
    }

    /** Whether the provider in use loads price histories (assumed so when market data is off). */
    boolean providesHistory() {
        PriceProvider provider = priceProvider.getIfAvailable();
        return provider == null || provider.providesHistory();
    }

    @Transactional(readOnly = true)
    public Optional<Long> findIdByIsin(String isin) {
        return instruments.findByIsin(isin).map(Instrument::getId);
    }

    /**
     * Saves a new instrument as resolved now. Its quote and price history are loaded in the background after commit,
     * and so are the countries and sectors of an equity or bond fund (from justETF, by ISIN).
     *
     * @throws org.springframework.dao.DataIntegrityViolationException if another request saved the ISIN meanwhile
     */
    public Long create(String isin, ResolvedInstrument resolved, Instant now) {
        Instrument instrument = new Instrument(
                isin,
                hasText(resolved.name()) ? resolved.name() : isin,
                resolved.currency() == null ? "EUR" : resolved.currency(),
                resolved.assetClass() == null ? AssetClass.OTHER : resolved.assetClass());
        instrument.setProductType(resolved.productType());
        instrument.setSymbol(resolved.symbol());
        instrument.setExchange(resolved.exchange());
        instrument.setListingResolvedAt(now);
        Instrument saved = instruments.saveAndFlush(instrument);
        if (priceKey().of(saved) != null) {
            events.publishEvent(new InstrumentPricesNeededEvent(saved.getId()));
        }
        if (ExposureService.readByIsin(saved.getAssetClass())) {
            events.publishEvent(new InstrumentExposureNeededEvent(saved.getId()));
        }
        return saved.getId();
    }

    /**
     * Links the instrument to the user with their tax settings: {@code taxRate} defaults to
     * {@link InstrumentService#DEFAULT_TAX_RATE}, {@code taxTreatment} to the product's usual one. 409
     * {@code DUPLICATE_ISIN} if it is already in the user's list.
     */
    public UserInstrument link(Long userId, Long instrumentId, BigDecimal taxRate, TaxTreatment taxTreatment) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        if (links.existsByUserIdAndInstrumentId(userId, instrumentId)) {
            throw new ConflictException(
                    ErrorCode.DUPLICATE_ISIN, "ISIN " + instrument.getIsin() + " is already in your instruments");
        }
        return links.saveAndFlush(new UserInstrument(
                userId,
                instrument,
                taxRate == null ? InstrumentService.DEFAULT_TAX_RATE : taxRate,
                taxTreatment == null
                        ? TaxTreatment.defaultFor(instrument.getProductType(), instrument.getAssetClass())
                        : taxTreatment));
    }

    /** Like {@link #link} but nothing happens when it is already linked; returns whether it linked it now. */
    public boolean linkIfAbsent(Long userId, Long instrumentId, BigDecimal taxRate) {
        if (links.existsByUserIdAndInstrumentId(userId, instrumentId)) {
            return false;
        }
        link(userId, instrumentId, taxRate, null);
        return true;
    }

    @Transactional(readOnly = true)
    public List<Long> idsNeedingResolution() {
        return instruments.findIdsNeedingResolution();
    }

    @Transactional(readOnly = true)
    public Optional<String> isinOf(Long instrumentId) {
        return instruments.findById(instrumentId).map(Instrument::getIsin);
    }

    /**
     * Applies a resolution to an existing instrument and marks it resolved. What the resolver does not know (no listing
     * from a source that lists none) stays as it is. A new symbol drops the quote and the intraday quotes of the old
     * listing, so the next refresh prices the new one; when prices are keyed by symbol it also drops the provider's
     * closes and loads the history again, as before. Daily closes carry their currency, so the others stay. A new
     * asset class reads the breakdowns again. Returns whether the symbol changed; false if the instrument is gone.
     */
    public boolean applyResolution(Long instrumentId, ResolvedInstrument resolved, Instant now) {
        // Locked: a refresh saving prices for the old key waits for this, then finds the key changed.
        Optional<Instrument> found = instruments.findByIdForUpdate(instrumentId);
        if (found.isEmpty()) {
            return false;
        }
        Instrument instrument = found.get();
        // What the source does not say (null) never overwrites what the instrument has.
        if (hasText(resolved.name())) {
            instrument.setName(resolved.name());
        }
        if (resolved.productType() != null) {
            instrument.setProductType(resolved.productType());
        }
        if (resolved.assetClass() != null && instrument.getAssetClass() != resolved.assetClass()) {
            instrument.setAssetClass(resolved.assetClass());
            instrument.setExposureFetchedAt(null);
        }
        boolean symbolChanged = false;
        if (resolved.listingKnown()) {
            symbolChanged = !Objects.equals(instrument.getSymbol(), resolved.symbol());
            instrument.setSymbol(resolved.symbol());
            instrument.setExchange(resolved.exchange());
            instrument.setCurrency(resolved.currency());
        }
        instrument.setListingResolvedAt(now);
        if (symbolChanged) {
            quotes.deleteById(instrumentId);
            intradayQuotes.deleteByInstrumentId(instrumentId);
            if (priceKey() == PriceKey.SYMBOL) {
                instrument.setHistoryLoadedAt(null);
                dailyPrices.deleteProviderClosesByInstrumentId(instrumentId);
            }
            if (priceKey().of(instrument) != null) {
                events.publishEvent(new InstrumentPricesNeededEvent(instrumentId));
            }
        }
        return symbolChanged;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** Marks an instrument no source knows as resolved, keeping what it has, so it is not asked for again. */
    public void markResolved(Long instrumentId, Instant now) {
        instruments.findByIdForUpdate(instrumentId).ifPresent(i -> i.setListingResolvedAt(now));
    }
}
