package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of market data for other packages: instruments, latest quotes and conversion to EUR. */
@Service
@Transactional(readOnly = true)
public class PriceService {

    public static final String BASE_CURRENCY = "EUR";
    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private final InstrumentRepository instruments;
    private final InstrumentQuoteRepository quotes;
    private final FxRateRepository fxRates;

    public PriceService(InstrumentRepository instruments, InstrumentQuoteRepository quotes, FxRateRepository fxRates) {
        this.instruments = instruments;
        this.quotes = quotes;
        this.fxRates = fxRates;
    }

    /** The instrument entity, for packages that reference it (trades). */
    public Instrument instrument(Long id) {
        return instruments.findById(id).orElseThrow(() -> new NotFoundException("Instrument not found"));
    }

    /** Latest quotes by instrument id; instruments without a quote are missing from the map. */
    public Map<Long, LatestPrice> latest(Collection<Long> instrumentIds) {
        if (instrumentIds.isEmpty()) {
            return Map.of();
        }
        return quotes.findByInstrumentIdIn(instrumentIds).stream()
                .map(q -> new LatestPrice(
                        q.getInstrumentId(),
                        q.getPrice(),
                        q.getCurrency(),
                        q.getPreviousClose(),
                        q.getQuotedAt(),
                        q.getFetchedAt()))
                .collect(Collectors.toMap(LatestPrice::instrumentId, Function.identity()));
    }

    /**
     * Converts {@code amount} from {@code currency} to EUR at the ECB rate of {@code date}, or of the last business day
     * before it. Empty when no rate is known. Not rounded: round when displaying.
     */
    public Optional<BigDecimal> toEur(BigDecimal amount, String currency, LocalDate date) {
        if (BASE_CURRENCY.equals(currency)) {
            return Optional.of(amount);
        }
        return fxRates.findFirstByCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(currency, date)
                .map(r -> amount.divide(r.getRate(), PRECISION));
    }
}
