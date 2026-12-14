package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.Region;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The region and currency of a country (ISO 3166-1 alpha-2), derived rather than typed (docs/phase-7-analysis.md).
 * Regions follow MSCI's developed-market split, except that the whole EU and EEA count as Europe, as the design asks.
 * Currencies are the euro for the euro area (Bulgaria since 2026) and the euroised European microstates, else the
 * JDK's ISO 4217 table.
 */
public final class CountryInfo {

    /** The currency of a country the JDK knows no currency for (e.g. Antarctica), or of an unknown code. */
    public static final String OTHER_CURRENCY = "OTHER";

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    /** Euro-area members plus the states that use the euro by agreement or unilaterally. */
    private static final Set<String> EURO = Set.of(
            "AT", "BE", "BG", "CY", "DE", "EE", "ES", "FI", "FR", "GR", "HR", "IE", "IT", "LT", "LU", "LV", "MT", "NL",
            "PT", "SI", "SK", "AD", "MC", "ME", "SM", "VA", "XK");

    private static final Set<String> EUROPE = Set.of(
            // EU
            "AT",
            "BE",
            "BG",
            "CY",
            "CZ",
            "DE",
            "DK",
            "EE",
            "ES",
            "FI",
            "FR",
            "GR",
            "HR",
            "HU",
            "IE",
            "IT",
            "LT",
            "LU",
            "LV",
            "MT",
            "NL",
            "PL",
            "PT",
            "RO",
            "SE",
            "SI",
            "SK",
            // EEA, United Kingdom, Switzerland
            "IS",
            "LI",
            "NO",
            "GB",
            "CH",
            // Western European microstates and Crown dependencies, listed with their neighbours by index providers
            "AD",
            "MC",
            "SM",
            "VA",
            "GI",
            "JE",
            "GG",
            "IM",
            "FO");

    private static final Map<String, Region> REGIONS = Stream.of(
                    Map.of("US", Region.NORTH_AMERICA, "CA", Region.NORTH_AMERICA, "JP", Region.JAPAN),
                    Stream.of("AU", "NZ", "HK", "SG", "IL")
                            .collect(Collectors.toMap(c -> c, c -> Region.ASIA_PACIFIC_DEVELOPED)),
                    EUROPE.stream().collect(Collectors.toMap(c -> c, c -> Region.EUROPE)))
            .flatMap(m -> m.entrySet().stream())
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

    private CountryInfo() {}

    /** Whether {@code code} is an ISO 3166-1 alpha-2 code, upper case. */
    public static boolean isCountry(String code) {
        return code != null && COUNTRIES.contains(code);
    }

    /** The region of a country; {@link Region#EMERGING_MARKETS} for every country not in a developed region. */
    public static Region region(String country) {
        return REGIONS.getOrDefault(country, Region.EMERGING_MARKETS);
    }

    /** The ISO 4217 code of the country's currency, or {@link #OTHER_CURRENCY} when it has none or is unknown. */
    public static String currency(String country) {
        if (EURO.contains(country)) {
            return "EUR";
        }
        if (!isCountry(country)) {
            return OTHER_CURRENCY;
        }
        try {
            Currency currency = Currency.getInstance(Locale.of("", country));
            return currency == null ? OTHER_CURRENCY : currency.getCurrencyCode();
        } catch (IllegalArgumentException e) {
            return OTHER_CURRENCY;
        }
    }
}
