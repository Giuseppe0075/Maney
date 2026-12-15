package com.giuseppesica.maney.marketdata.service;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Resolves, by ISIN, the instruments whose name and listing the server has not resolved yet ({@code
 * listing_resolved_at} null: those that existed before instruments were shared, docs/shared-instruments.md). Run by the
 * scheduled refresh and once at startup, on the market-data worker. Deliberately <b>not</b> transactional: the resolver
 * is called with no transaction open, and each instrument is saved in its own short transaction.
 */
@Service
public class InstrumentResolutionService {

    private static final Logger log = LoggerFactory.getLogger(InstrumentResolutionService.class);

    private final InstrumentCatalog catalog;
    private final ObjectProvider<IsinResolver> resolver;
    private final Clock clock;

    public InstrumentResolutionService(InstrumentCatalog catalog, ObjectProvider<IsinResolver> resolver, Clock clock) {
        this.catalog = catalog;
        this.resolver = resolver;
        this.clock = clock;
    }

    /** Whether some instrument is still to resolve (false when there is no resolver: nothing would happen). */
    public boolean hasPending() {
        return resolver.getIfAvailable() != null
                && !catalog.idsNeedingResolution().isEmpty();
    }

    /**
     * Resolves every pending instrument once. An ISIN no source knows is marked resolved and keeps what it has; when
     * the sources cannot be reached the instrument stays pending, untouched, for the next run. Returns how many were
     * resolved (found or not).
     */
    public int resolvePending() {
        IsinResolver isinResolver = resolver.getIfAvailable();
        if (isinResolver == null) {
            return 0;
        }
        List<Long> pending = catalog.idsNeedingResolution();
        int resolved = 0;
        for (Long id : pending) {
            try {
                Optional<String> isin = catalog.isinOf(id);
                if (isin.isEmpty()) {
                    continue;
                }
                Optional<ResolvedInstrument> found = isinResolver.resolve(isin.get());
                if (found.isPresent()) {
                    boolean moved = catalog.applyResolution(id, found.get(), clock.instant());
                    log.info(
                            "Instrument {} ({}) resolved{}",
                            id,
                            isin.get(),
                            moved
                                    ? ": now priced from "
                                            + Objects.requireNonNullElse(
                                                    found.get().symbol(), "its ISIN")
                                    : "");
                } else {
                    catalog.markResolved(id, clock.instant());
                    log.info("Instrument {} ({}) is known to no source: kept as it is", id, isin.get());
                }
                resolved++;
            } catch (MarketDataUnavailableException e) {
                log.warn("Instrument {} not resolved, retried on the next run: {}", id, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Instrument {} not resolved, retried on the next run", id, e);
            }
        }
        return resolved;
    }
}
