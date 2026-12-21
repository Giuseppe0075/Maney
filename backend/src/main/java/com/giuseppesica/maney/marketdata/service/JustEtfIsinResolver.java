package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves an ISIN from justETF's profile page (ETFs and ETCs), read through the {@link ExposurePageFetcher} so it shares
 * the pacing of the other justETF reads; for an ISIN justETF does not know (a share, say), from the price provider's
 * search. See docs/shared-instruments.md, "Resolution".
 */
public class JustEtfIsinResolver implements IsinResolver {

    private static final Logger log = LoggerFactory.getLogger(JustEtfIsinResolver.class);
    private static final Pattern SYMBOL = Pattern.compile("[A-Za-z0-9.^=_-]{1,32}");
    /** Yahoo-style suffixes of EUR venues, preferred among search hits. */
    private static final Set<String> EUR_SUFFIXES =
            Set.of("DE", "MI", "AS", "PA", "F", "BR", "MC", "VI", "LS", "HE", "IR");

    private final ExposurePageFetcher fetcher;
    private final JustEtfExposureSource justEtf;
    private final PriceProvider priceProvider;
    private final SecuritySearch securities;

    public JustEtfIsinResolver(
            ExposurePageFetcher fetcher,
            JustEtfExposureSource justEtf,
            PriceProvider priceProvider,
            SecuritySearch securities) {
        this.fetcher = fetcher;
        this.justEtf = justEtf;
        this.priceProvider = priceProvider;
        this.securities = securities;
    }

    @Override
    public Optional<ResolvedInstrument> resolve(String isin) {
        String page;
        try {
            page = fetcher.fetch(justEtf, JustEtfExposureSource.refOf(isin));
        } catch (ExposureNoDataException e) {
            return fromSearch(isin);
        } catch (ExposureFetchException e) {
            throw new MarketDataUnavailableException("justETF profile of " + isin + ": " + e.getMessage());
        }
        JustEtfProfile profile;
        try {
            profile = JustEtfProfile.parse(page);
        } catch (ExposureFetchException e) {
            throw new MarketDataUnavailableException("justETF profile of " + isin + ": " + e.getMessage());
        }
        if (!isin.equals(profile.isin())) {
            throw new MarketDataUnavailableException(
                    "justETF answered the profile of " + profile.isin() + " for " + isin);
        }
        return Optional.of(fromProfile(profile));
    }

    /**
     * The profile as a resolution: the chosen listing, or a definite none (Deutsche Börse by ISIN, in EUR) when the
     * page lists venues but none Google Finance knows. A page with no listing rows at all (its layout may have changed)
     * says nothing about the listing: the stored one is kept.
     */
    static ResolvedInstrument fromProfile(JustEtfProfile profile) {
        if (profile.listings().isEmpty()) {
            return new ResolvedInstrument(
                    profile.name(), profile.productType(), profile.assetClass(), null, null, null, false);
        }
        Optional<JustEtfProfile.Choice> choice = profile.choose();
        return new ResolvedInstrument(
                profile.name(),
                profile.productType(),
                profile.assetClass(),
                choice.map(JustEtfProfile.Choice::symbol).orElse(null),
                choice.map(JustEtfProfile.Choice::exchange).orElse(null),
                choice.map(JustEtfProfile.Choice::currency).orElse("EUR"),
                true);
    }

    /**
     * The price provider's search hits for the ISIN, named and typed by onvista's when the provider does not say (Deutsche
     * Börse never does); empty when neither knows it. Known only to onvista, its listing is left unknown. A share onvista
     * knows, with a provider keyed by ISIN, needs no provider search: it is priced by its ISIN in EUR (Deutsche Börse's
     * search reads trade files a few seconds apart, which would keep the user waiting for minutes).
     */
    Optional<ResolvedInstrument> fromSearch(String isin) {
        Optional<SecuritySearch.Security> security = SecuritySearch.withIsin(isin, securities.search(isin));
        if (priceProvider.key() == PriceKey.ISIN
                && security.filter(s -> s.kind() == SecuritySearch.Kind.STOCK).isPresent()) {
            return Optional.of(
                    withSecurity(new ResolvedInstrument(null, null, null, null, null, "EUR", true), security.get()));
        }
        List<InstrumentCandidate> candidates = priceProvider.search(isin);
        if (candidates.isEmpty() && security.isEmpty()) {
            log.info("No source knows ISIN {}", isin);
            return Optional.empty();
        }
        ResolvedInstrument listing = candidates.isEmpty()
                ? new ResolvedInstrument(null, null, null, null, null, null, false)
                : fromCandidates(isin, candidates);
        return Optional.of(security.map(s -> withSecurity(listing, s)).orElse(listing));
    }

    /** Fills what the listing's source does not say from onvista's hit: its name and, for a share, STOCK and EQUITY. */
    static ResolvedInstrument withSecurity(ResolvedInstrument listing, SecuritySearch.Security security) {
        boolean stock = security.kind() == SecuritySearch.Kind.STOCK;
        return new ResolvedInstrument(
                listing.name() != null ? listing.name() : truncate(security.name(), JustEtfProfile.MAX_NAME_LENGTH),
                listing.productType() != null ? listing.productType() : stock ? ProductType.STOCK : null,
                listing.assetClass() != null ? listing.assetClass() : stock ? AssetClass.EQUITY : null,
                listing.symbol(),
                listing.exchange(),
                listing.currency(),
                listing.listingKnown());
    }

    /**
     * The first hit on a EUR venue, else the first hit. A share (Yahoo's {@code EQUITY}) is an equity {@code STOCK};
     * any other type, or none (Deutsche Börse's search), leaves product and asset class unknown (null): justETF does not
     * know the ISIN, so it is no UCITS fund Maney can vouch for. The name is the pick's, else any hit's, else unknown.
     */
    static ResolvedInstrument fromCandidates(String isin, List<InstrumentCandidate> candidates) {
        InstrumentCandidate pick = candidates.stream()
                .filter(c -> c.symbol() != null && EUR_SUFFIXES.contains(suffix(c.symbol())))
                .findFirst()
                .orElse(candidates.getFirst());
        ProductType productType = productType(pick.type());
        String symbol = pick.symbol() != null && SYMBOL.matcher(pick.symbol()).matches() ? pick.symbol() : null;
        String name = java.util.stream.Stream.concat(java.util.stream.Stream.of(pick), candidates.stream())
                .map(InstrumentCandidate::name)
                .filter(n -> n != null && !n.isBlank())
                .map(String::trim)
                .findFirst()
                .orElse(null);
        String exchange = pick.exchange() == null || pick.exchange().isBlank()
                ? null
                : pick.exchange().trim();
        String currency = pick.currency() != null && Money.isKnownCurrency(pick.currency()) ? pick.currency() : "EUR";
        return new ResolvedInstrument(
                name == null ? null : truncate(name, JustEtfProfile.MAX_NAME_LENGTH),
                productType,
                productType == ProductType.STOCK ? AssetClass.EQUITY : null,
                symbol,
                exchange == null ? null : truncate(exchange, JustEtfProfile.MAX_EXCHANGE_LENGTH),
                currency,
                symbol != null);
    }

    private static ProductType productType(String type) {
        if (type == null) {
            return null;
        }
        return "EQUITY".equals(type.trim().toUpperCase(Locale.ROOT)) ? ProductType.STOCK : null;
    }

    private static String suffix(String symbol) {
        int dot = symbol.lastIndexOf('.');
        return dot < 0 ? "" : symbol.substring(dot + 1).toUpperCase(Locale.ROOT);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
