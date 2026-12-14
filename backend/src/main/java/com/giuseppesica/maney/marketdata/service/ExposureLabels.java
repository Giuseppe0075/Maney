package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.Sector;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * How issuer labels map to Maney's keys (docs/exposure-sources.md): country names to ISO codes, GICS sector names
 * (iShares, Invesco), ICB industry codes (Vanguard) and justETF's sectors to {@link Sector}s. Cash and "other" rows are skipped; anything else that
 * does not map fails the fetch, so a new label is noticed instead of silently dropped.
 */
public final class ExposureLabels {

    /** Country rows that are not a country. */
    private static final Set<String> SKIPPED_COUNTRIES = Set.of(
            "cash",
            "cash and/or derivatives",
            "cash and derivatives",
            "cash & derivatives",
            "cash/derivatives",
            "derivatives",
            "other",
            "others");

    /** Names the JDK spells differently from the issuers. */
    private static final Map<String, String> COUNTRY_ALIASES = Map.ofEntries(
            Map.entry("united states of america", "US"),
            Map.entry("usa", "US"),
            Map.entry("u.s.", "US"),
            Map.entry("uk", "GB"),
            Map.entry("great britain", "GB"),
            Map.entry("south korea", "KR"),
            Map.entry("korea", "KR"),
            Map.entry("korea (south)", "KR"),
            Map.entry("korea, republic of", "KR"),
            Map.entry("republic of korea", "KR"),
            Map.entry("taiwan", "TW"),
            Map.entry("taiwan, province of china", "TW"),
            Map.entry("hong kong", "HK"),
            Map.entry("macau", "MO"),
            Map.entry("macao", "MO"),
            Map.entry("czech republic", "CZ"),
            Map.entry("russia", "RU"),
            Map.entry("russian federation", "RU"),
            Map.entry("turkey", "TR"),
            Map.entry("turkiye", "TR"),
            Map.entry("vietnam", "VN"),
            Map.entry("viet nam", "VN"),
            Map.entry("ivory coast", "CI"),
            Map.entry("cote d'ivoire", "CI"),
            Map.entry("slovak republic", "SK"),
            Map.entry("uae", "AE"),
            Map.entry("china (mainland)", "CN"),
            Map.entry("mainland china", "CN"));

    /** The JDK's English country names, lower case. */
    private static final Map<String, String> COUNTRY_NAMES = countryNames();

    private static final Set<String> SKIPPED_SECTORS =
            Set.of("cash", "cash and/or derivatives", "cash and derivatives", "derivatives", "other", "others");

    private static final Map<String, Sector> GICS_SECTORS = Map.ofEntries(
            Map.entry("information technology", Sector.INFORMATION_TECHNOLOGY),
            Map.entry("financials", Sector.FINANCIALS),
            Map.entry("industrials", Sector.INDUSTRIALS),
            Map.entry("health care", Sector.HEALTH_CARE),
            Map.entry("consumer discretionary", Sector.CONSUMER_DISCRETIONARY),
            Map.entry("communication", Sector.COMMUNICATION_SERVICES),
            Map.entry("communication services", Sector.COMMUNICATION_SERVICES),
            Map.entry("consumer staples", Sector.CONSUMER_STAPLES),
            Map.entry("energy", Sector.ENERGY),
            Map.entry("materials", Sector.MATERIALS),
            Map.entry("utilities", Sector.UTILITIES),
            Map.entry("real estate", Sector.REAL_ESTATE));

    /** ICB industries; an approximation of GICS (technology and telecommunications are wider or narrower). */
    private static final Map<String, Sector> ICB_INDUSTRIES = Map.ofEntries(
            Map.entry("10", Sector.INFORMATION_TECHNOLOGY),
            Map.entry("15", Sector.COMMUNICATION_SERVICES),
            Map.entry("20", Sector.HEALTH_CARE),
            Map.entry("30", Sector.FINANCIALS),
            Map.entry("35", Sector.REAL_ESTATE),
            Map.entry("40", Sector.CONSUMER_DISCRETIONARY),
            Map.entry("45", Sector.CONSUMER_STAPLES),
            Map.entry("50", Sector.INDUSTRIALS),
            Map.entry("55", Sector.MATERIALS),
            Map.entry("60", Sector.ENERGY),
            Map.entry("65", Sector.UTILITIES));

    /**
     * justETF's sectors (its own classification, close to FactSet's) to the nearest GICS sector: real estate is part
     * of "Finance", and the internet platforms of "Technology", so the result is approximate.
     */
    private static final Map<String, Sector> JUSTETF_SECTORS = Map.ofEntries(
            Map.entry("technology", Sector.INFORMATION_TECHNOLOGY),
            Map.entry("finance", Sector.FINANCIALS),
            Map.entry("healthcare", Sector.HEALTH_CARE),
            Map.entry("health care", Sector.HEALTH_CARE),
            Map.entry("consumer non-cyclicals", Sector.CONSUMER_STAPLES),
            Map.entry("consumer cyclicals", Sector.CONSUMER_DISCRETIONARY),
            Map.entry("consumer services", Sector.CONSUMER_DISCRETIONARY),
            Map.entry("industrials", Sector.INDUSTRIALS),
            Map.entry("business services", Sector.INDUSTRIALS),
            Map.entry("energy", Sector.ENERGY),
            Map.entry("non-energy materials", Sector.MATERIALS),
            Map.entry("utilities", Sector.UTILITIES),
            Map.entry("telecommunication", Sector.COMMUNICATION_SERVICES),
            Map.entry("real estate", Sector.REAL_ESTATE));

    /** justETF rows that are not a company sector: government bonds and the like, and "Other". */
    private static final Set<String> SKIPPED_JUSTETF_SECTORS = Set.of("other", "others", "non-corporate", "cash");

    /** Vanguard's "Other" row. */
    private static final Set<String> SKIPPED_ICB_CODES = Set.of("32201");

    private ExposureLabels() {}

    /** Whether a country row is cash or "other", which is skipped. */
    public static boolean isSkippedCountry(String label) {
        return SKIPPED_COUNTRIES.contains(normalize(label));
    }

    /** The ISO code of an English country name (case-insensitive), with the aliases issuers use. */
    public static Optional<String> countryCode(String name) {
        String key = normalize(name);
        String code = COUNTRY_ALIASES.get(key);
        return Optional.ofNullable(code != null ? code : COUNTRY_NAMES.get(key));
    }

    public static boolean isSkippedSector(String label) {
        return SKIPPED_SECTORS.contains(normalize(label));
    }

    /** A GICS sector by its English name (iShares writes "Communication" for communication services). */
    public static Optional<Sector> gicsSector(String name) {
        return Optional.ofNullable(GICS_SECTORS.get(normalize(name)));
    }

    public static boolean isSkippedJustEtfSector(String label) {
        return SKIPPED_JUSTETF_SECTORS.contains(normalize(label));
    }

    /** A sector by justETF's name for it. */
    public static Optional<Sector> justEtfSector(String name) {
        return Optional.ofNullable(JUSTETF_SECTORS.get(normalize(name)));
    }

    public static boolean isSkippedIcbCode(String code) {
        return code != null && SKIPPED_ICB_CODES.contains(code.trim());
    }

    /** A sector by ICB industry code (Vanguard). */
    public static Optional<Sector> icbSector(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(ICB_INDUSTRIES.get(code.trim()));
    }

    /** Lower case, accents of the usual Latin letters removed, whitespace collapsed. */
    private static String normalize(String label) {
        if (label == null) {
            return "";
        }
        String folded = Normalizer.normalize(label, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('’', '\'');
        return folded.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static Map<String, String> countryNames() {
        Map<String, String> names = new HashMap<>();
        for (String code : Locale.getISOCountries()) {
            names.put(normalize(Locale.of("", code).getDisplayCountry(Locale.ENGLISH)), code);
        }
        return Map.copyOf(names);
    }
}
