package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.dto.ExposureAutomaticResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureRequest;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureWeight;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ExposureDimension;
import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.ExposureOrigin;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentExposure;
import com.giuseppesica.maney.marketdata.model.InstrumentExposureRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Country and sector weights of the instruments (docs/phase-7-analysis.md). Global like the instruments: any logged-in
 * user may read and edit them. Weights read from an issuer page (docs/exposure-sources.md) are written here too, by
 * short transactions that {@link ExposureSourceService} calls around the network call.
 */
@Service
@Transactional
public class ExposureService {

    /** Factsheets round, so a dimension may add up to a little more than 100. */
    public static final BigDecimal MAX_TOTAL = new BigDecimal("100.05");

    /** {@code exposure_fetch_error}'s length. */
    static final int MAX_ERROR_LENGTH = 255;

    /** Unlinked funds of these classes get their weights from justETF by ISIN (docs/exposure-sources.md). */
    static final Set<AssetClass> READ_BY_ISIN = Set.of(AssetClass.EQUITY, AssetClass.BOND);

    private static final Set<String> SECTORS =
            Arrays.stream(Sector.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    private final InstrumentRepository instruments;
    private final InstrumentExposureRepository exposures;
    private final Clock clock;

    public ExposureService(InstrumentRepository instruments, InstrumentExposureRepository exposures, Clock clock) {
        this.instruments = instruments;
        this.exposures = exposures;
        this.clock = clock;
    }

    /** 404 for an unknown instrument; empty lists when nothing was typed. */
    @Transactional(readOnly = true)
    public ExposureResponse get(Long instrumentId) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        return toResponse(instrument, exposures.findByInstrumentId(instrumentId));
    }

    /**
     * Saves the typed dimensions of the request (a missing one stays as it is) and sets {@code exposure_updated_at}.
     * While linked, 409 {@code EXPOSURE_LINKED} for a dimension the page publishes; clearing another one gives it back
     * to justETF at the next read. 400 with {@code EXPOSURE_KEY} for an unknown or repeated key (with {@code
     * dimension}, {@code index} and {@code key}), with {@code EXPOSURE_TOTAL} for a list adding up to more than {@link
     * #MAX_TOTAL} (with {@code dimension} and {@code total}).
     */
    public ExposureResponse replace(Long instrumentId, ExposureRequest request) {
        // Locked, so two concurrent edits of the same instrument apply one after the other.
        Instrument instrument = lock(instrumentId);
        // After the lock, so a link saved meanwhile is seen.
        boolean linked = instrument.getExposureSourceIssuer() != null;
        if (linked
                && ((request.countries() != null && instrument.getExposureCountryOrigin() == ExposureOrigin.PAGE)
                        || (request.sectors() != null
                                && instrument.getExposureSectorOrigin() == ExposureOrigin.PAGE))) {
            throw new ConflictException(
                    ErrorCode.EXPOSURE_LINKED, "These weights are read from the fund's page: unlink it to type them");
        }
        // Both parsed first, so a bad list saves nothing.
        List<InstrumentExposure> countries = request.countries() == null
                ? null
                : parse(instrumentId, ExposureDimension.COUNTRY, request.countries(), CountryInfo::isCountry);
        List<InstrumentExposure> sectors = request.sectors() == null
                ? null
                : parse(instrumentId, ExposureDimension.SECTOR, request.sectors(), SECTORS::contains);
        if (countries != null) {
            exposures.deleteByInstrumentIdAndDimension(instrumentId, ExposureDimension.COUNTRY);
            exposures.saveAll(countries);
            instrument.setExposureCountryOrigin(countries.isEmpty() ? null : ExposureOrigin.TYPED);
        }
        if (sectors != null) {
            exposures.deleteByInstrumentIdAndDimension(instrumentId, ExposureDimension.SECTOR);
            exposures.saveAll(sectors);
            instrument.setExposureSectorOrigin(sectors.isEmpty() ? null : ExposureOrigin.TYPED);
        }
        if (countries != null || sectors != null) {
            instrument.setExposureUpdatedAt(clock.instant());
        }
        if ((countries != null && countries.isEmpty()) || (sectors != null && sectors.isEmpty())) {
            // Back to automatic: the next background read (when a report is served) asks justETF again, for a linked
            // instrument and for an unlinked equity or bond fund alike.
            instrument.setExposureFetchedAt(null);
        }
        return toResponse(instrument, exposures.findByInstrumentId(instrumentId));
    }

    /**
     * The weights of {@code instrumentIds}, for the reports; instruments without any weight map to {@link
     * Exposure#NONE}.
     */
    @Transactional(readOnly = true)
    public Map<Long, Exposure> exposures(Collection<Long> instrumentIds) {
        Map<Long, Exposure> result = new HashMap<>();
        if (instrumentIds.isEmpty()) {
            return result;
        }
        Map<Long, Map<String, BigDecimal>> countries = new HashMap<>();
        Map<Long, Map<String, BigDecimal>> sectors = new HashMap<>();
        for (InstrumentExposure row : exposures.findByInstrumentIdIn(instrumentIds)) {
            Map<Long, Map<String, BigDecimal>> target =
                    row.getDimension() == ExposureDimension.COUNTRY ? countries : sectors;
            target.computeIfAbsent(row.getInstrumentId(), id -> new LinkedHashMap<>())
                    .put(row.getKey(), row.getWeight());
        }
        for (Long id : instrumentIds) {
            result.put(
                    id,
                    new Exposure(
                            Map.copyOf(countries.getOrDefault(id, Map.of())),
                            Map.copyOf(sectors.getOrDefault(id, Map.of()))));
        }
        return result;
    }

    /**
     * What a fetch outside any transaction needs: the ISIN, the linked page (null when none), and what decides whether
     * justETF fills a gap.
     */
    public record SourceTarget(
            Long instrumentId,
            String isin,
            SourceRef ref,
            Instant fetchedAt,
            AssetClass assetClass,
            ExposureOrigin countriesOrigin,
            ExposureOrigin sectorsOrigin) {

        /** Whether the weights are read from justETF by ISIN: unlinked, and an equity or bond fund. */
        public boolean readByIsin() {
            return ref == null && ExposureService.readByIsin(assetClass);
        }

        /**
         * Whether {@code page}, about to be saved for {@code ref}, leaves a used dimension empty that justETF may fill:
         * not typed by hand, and not one the same page published before (that read fails). Never when the page is
         * justETF's own.
         */
        public boolean needsFallback(SourceRef ref, FetchedExposure page) {
            boolean sameLink = ref.equals(this.ref);
            return ref.issuer() != ExposureIssuer.JUSTETF
                    && (gap(page.countries(), countriesOrigin, sameLink)
                            || (assetClass == AssetClass.EQUITY && gap(page.sectors(), sectorsOrigin, sameLink)));
        }

        private static boolean gap(FetchedExposure.Dimension fromPage, ExposureOrigin origin, boolean sameLink) {
            return fromPage.isEmpty() && origin != ExposureOrigin.TYPED && !(sameLink && origin == ExposureOrigin.PAGE);
        }
    }

    /**
     * What justETF gave to fill the gaps: its read (null when not asked, not covering the fund, or failing), and why it
     * failed (null unless it did).
     */
    public record Fallback(FetchedExposure read, String problem) {

        public static final Fallback NONE = new Fallback(null, null);

        /** Why justETF could not fill {@code dimension}; null when it could or was not asked. */
        String problem(ExposureDimension dimension) {
            if (problem != null) {
                return problem;
            }
            if (read == null) {
                return null;
            }
            return (dimension == ExposureDimension.COUNTRY ? read.countries() : read.sectors()).problem();
        }
    }

    /** 404 for an unknown instrument. */
    @Transactional(readOnly = true)
    public SourceTarget sourceTarget(Long instrumentId) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        return new SourceTarget(
                instrument.getId(),
                instrument.getIsin(),
                storedRef(instrument),
                instrument.getExposureFetchedAt(),
                instrument.getAssetClass(),
                instrument.getExposureCountryOrigin(),
                instrument.getExposureSectorOrigin());
    }

    /**
     * Linked instruments whose last attempt was at or before {@code cutoff}, or at or before {@code errorCutoff} when it
     * failed or left a gap justETF could not fill.
     */
    @Transactional(readOnly = true)
    public List<Long> instrumentsWithSourceFetchedBefore(Instant cutoff, Instant errorCutoff) {
        return instruments.findIdsWithExposureSourceFetchedBefore(cutoff, errorCutoff);
    }

    /**
     * Unlinked equity and bond funds with a list justETF may fill (not every used list typed) whose last read was at or
     * before {@code cutoff}, or at or before {@code errorCutoff} when it failed.
     */
    @Transactional(readOnly = true)
    public List<Long> instrumentsReadByIsinFetchedBefore(Instant cutoff, Instant errorCutoff) {
        return instruments.findUnlinkedIdsToFillFetchedBefore(
                READ_BY_ISIN, AssetClass.EQUITY, ExposureOrigin.TYPED, cutoff, errorCutoff);
    }

    /** Whether an unlinked instrument of {@code assetClass} gets its weights from justETF by ISIN. */
    public static boolean readByIsin(AssetClass assetClass) {
        return READ_BY_ISIN.contains(assetClass);
    }

    /**
     * Links the page and replaces the weights with what it says, justETF's ({@code fallback}) filling what it does not
     * publish; 404 for an unknown instrument.
     *
     * @throws ExposureFetchException if the page's weights cannot be stored (nothing is saved)
     */
    public ExposureResponse linkSource(
            Long instrumentId, SourceRef ref, FetchedExposure fetched, Fallback fallback, Instant fetchedAt) {
        return applySource(lock(instrumentId), ref, fetched, fallback, fetchedAt);
    }

    /**
     * Replaces the weights with what the page says, if the instrument is still linked to {@code ref}; empty (nothing
     * saved) when it was unlinked, linked elsewhere or deleted since the fetch started.
     *
     * @throws ExposureFetchException if the page's weights cannot be stored (nothing is saved)
     */
    public Optional<ExposureResponse> refreshFromSource(
            Long instrumentId, SourceRef ref, FetchedExposure fetched, Fallback fallback, Instant fetchedAt) {
        return instruments
                .findByIdForUpdate(instrumentId)
                .filter(i -> ref.equals(storedRef(i)))
                .map(i -> applySource(i, ref, fetched, fallback, fetchedAt));
    }

    /**
     * Records a failed attempt (the weights stay as they are), if the instrument is still linked to {@code ref}.
     * Returns whether it was recorded.
     */
    public boolean recordSourceFailure(Long instrumentId, SourceRef ref, String error, Instant fetchedAt) {
        Optional<Instrument> instrument =
                instruments.findByIdForUpdate(instrumentId).filter(i -> ref.equals(storedRef(i)));
        instrument.ifPresent(i -> {
            i.setExposureFetchedAt(fetchedAt);
            i.setExposureFetchError(truncate(error));
        });
        return instrument.isPresent();
    }

    /**
     * Saves an automatic read of justETF by ISIN (docs/exposure-sources.md, "Automatic justETF by ISIN"), if the
     * instrument is still unlinked and an equity or bond fund; empty (nothing saved) otherwise. {@code justEtf} is
     * null when justETF does not cover the fund, {@code failure} why it could not be read (then only the attempt and
     * the error are recorded). Per list: typed weights stay; otherwise justETF's, or the ones it gave before when it
     * has none now. Countries are always used, sectors only for equity funds, as for linked pages.
     */
    public Optional<ExposureResponse> refreshByIsin(
            Long instrumentId, FetchedExposure justEtf, String failure, Instant at) {
        Optional<Instrument> locked = instruments
                .findByIdForUpdate(instrumentId)
                .filter(i -> i.getExposureSourceIssuer() == null && readByIsin(i.getAssetClass()));
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        Instrument instrument = locked.get();
        instrument.setExposureFetchedAt(at);
        if (failure != null) {
            instrument.setExposureFetchError(truncate(failure));
            return Optional.of(toResponse(instrument, exposures.findByInstrumentId(instrumentId)));
        }
        boolean readSectors = instrument.getAssetClass() == AssetClass.EQUITY;
        List<InstrumentExposure> current = exposures.findValuesByInstrumentId(instrumentId).stream()
                .map(v -> new InstrumentExposure(instrumentId, v.dimension(), v.key(), v.weight()))
                .toList();
        Pick countries = pick(
                instrumentId,
                ExposureDimension.COUNTRY,
                true,
                Map.of(),
                null,
                justEtf == null ? null : justEtf.countries(),
                instrument.getExposureCountryOrigin(),
                current,
                false);
        Pick sectors = pick(
                instrumentId,
                ExposureDimension.SECTOR,
                readSectors,
                Map.of(),
                null,
                justEtf == null ? null : justEtf.sectors(),
                instrument.getExposureSectorOrigin(),
                current,
                false);
        List<String> unfilled = new ArrayList<>();
        if (justEtf != null && countries.origin() == null && justEtf.countries().problem() != null) {
            unfilled.add("countries (" + justEtf.countries().problem() + ")");
        }
        if (justEtf != null
                && readSectors
                && sectors.origin() == null
                && justEtf.sectors().problem() != null) {
            unfilled.add("sectors (" + justEtf.sectors().problem() + ")");
        }
        List<InstrumentExposure> rows = new ArrayList<>(countries.rows());
        rows.addAll(sectors.rows());
        boolean changed = !keyed(rows).equals(keyed(current));
        if (changed) {
            exposures.deleteByInstrumentId(instrumentId);
            exposures.saveAll(rows);
            instrument.setExposureUpdatedAt(at);
        }
        instrument.setExposureCountryOrigin(countries.origin());
        instrument.setExposureSectorOrigin(sectors.origin());
        if (countries.fresh() || sectors.fresh()) {
            instrument.setExposureAsOf(older(countries.asOf(), sectors.asOf()));
        } else if (rows.isEmpty()) {
            instrument.setExposureAsOf(null);
        }
        instrument.setExposureFetchError(
                unfilled.isEmpty() ? null : truncate("justETF could not fill the " + String.join(" and ", unfilled)));
        return Optional.of(toResponse(instrument, changed ? rows : current));
    }

    /** Unlinks the page: the weights stay and become typed ones; its dates and error are cleared. */
    public ExposureResponse unlinkSource(Long instrumentId) {
        Instrument instrument = lock(instrumentId);
        if (instrument.getExposureCountryOrigin() != null) {
            instrument.setExposureCountryOrigin(ExposureOrigin.TYPED);
        }
        if (instrument.getExposureSectorOrigin() != null) {
            instrument.setExposureSectorOrigin(ExposureOrigin.TYPED);
        }
        instrument.setExposureSourceIssuer(null);
        instrument.setExposureSourceProduct(null);
        instrument.setExposureSourceSlug(null);
        instrument.setExposureAsOf(null);
        instrument.setExposureFetchedAt(null);
        instrument.setExposureFetchError(null);
        return toResponse(instrument, exposures.findByInstrumentId(instrumentId));
    }

    /**
     * Normalizes the page's weights and saves them with the link (docs/exposure-sources.md, "Gaps"). Per dimension:
     * the page's weights when it has them; otherwise typed ones are kept; otherwise justETF's ({@code fallback}), or
     * the ones justETF gave before when it could not be read now. Countries are always used, sectors only for equity
     * funds (others keep their asset-class sector slice). Fails, saving nothing, when a used dimension of the page has
     * a problem, when the page has no usable weights at all, when a dimension the page published comes back empty
     * from the same page, or when its weights do not pass the same validation as typed ones.
     */
    private ExposureResponse applySource(
            Instrument instrument, SourceRef ref, FetchedExposure fetched, Fallback fallback, Instant at) {
        Long id = instrument.getId();
        boolean readSectors = instrument.getAssetClass() == AssetClass.EQUITY;
        Map<String, BigDecimal> pageCountries = usable(fetched.countries());
        Map<String, BigDecimal> pageSectors = readSectors ? usable(fetched.sectors()) : Map.of();
        FetchedExposure justEtf = fallback.read();
        // Values, not entities: loaded entities would clash with the new rows of the same keys.
        List<InstrumentExposure> current = exposures.findValuesByInstrumentId(id).stream()
                .map(v -> new InstrumentExposure(id, v.dimension(), v.key(), v.weight()))
                .toList();
        boolean sameLink = ref.equals(storedRef(instrument));
        Pick countries = pick(
                id,
                ExposureDimension.COUNTRY,
                true,
                pageCountries,
                fetched.countries().asOf(),
                justEtf == null ? null : justEtf.countries(),
                instrument.getExposureCountryOrigin(),
                current,
                sameLink);
        Pick sectors = pick(
                id,
                ExposureDimension.SECTOR,
                readSectors,
                pageSectors,
                fetched.sectors().asOf(),
                justEtf == null ? null : justEtf.sectors(),
                instrument.getExposureSectorOrigin(),
                current,
                sameLink);
        // Neither the page nor justETF gave anything: as before justETF, a page without weights.
        if (!countries.fresh() && !sectors.fresh()) {
            throw new ExposureFetchException(
                    readSectors
                            ? "The page has no country or sector weights"
                            : "The page has no country weights (only countries are read for non-equity funds)");
        }
        // A used list left empty because justETF failed: noted (and read again after a day).
        List<String> unfilled = new ArrayList<>();
        String countriesProblem = fallback.problem(ExposureDimension.COUNTRY);
        if (countries.origin() == null && countriesProblem != null) {
            unfilled.add("countries (" + countriesProblem + ")");
        }
        String sectorsProblem = fallback.problem(ExposureDimension.SECTOR);
        if (readSectors && sectors.origin() == null && sectorsProblem != null) {
            unfilled.add("sectors (" + sectorsProblem + ")");
        }
        List<InstrumentExposure> rows = new ArrayList<>(countries.rows());
        rows.addAll(sectors.rows());
        boolean changed = !keyed(rows).equals(keyed(current));
        if (changed) {
            exposures.deleteByInstrumentId(id);
            exposures.saveAll(rows);
            instrument.setExposureUpdatedAt(at);
        }
        instrument.setExposureSourceIssuer(ref.issuer());
        instrument.setExposureSourceProduct(ref.product());
        instrument.setExposureSourceSlug(ref.slug());
        instrument.setExposureCountryOrigin(countries.origin());
        instrument.setExposureSectorOrigin(sectors.origin());
        instrument.setExposureAsOf(older(countries.asOf(), sectors.asOf()));
        instrument.setExposureFetchedAt(at);
        instrument.setExposureFetchError(
                unfilled.isEmpty() ? null : truncate("justETF could not fill the " + String.join(" and ", unfilled)));
        return toResponse(instrument, changed ? rows : current);
    }

    /**
     * A dimension's rows to save, where they come from, the date of the weights read now (null if none), and whether
     * they were read now (from the page or justETF).
     */
    private record Pick(List<InstrumentExposure> rows, ExposureOrigin origin, LocalDate asOf, boolean fresh) {

        static final Pick NONE = new Pick(List.of(), null, null, false);
    }

    private static Pick pick(
            Long id,
            ExposureDimension dimension,
            boolean used,
            Map<String, BigDecimal> fromPage,
            LocalDate pageAsOf,
            FetchedExposure.Dimension fromJustEtf,
            ExposureOrigin origin,
            List<InstrumentExposure> current,
            boolean sameLink) {
        if (!fromPage.isEmpty()) {
            return new Pick(validated(id, dimension, fromPage), ExposureOrigin.PAGE, pageAsOf, true);
        }
        List<InstrumentExposure> kept =
                current.stream().filter(r -> r.getDimension() == dimension).toList();
        if (origin == ExposureOrigin.TYPED && !kept.isEmpty()) {
            return new Pick(kept, ExposureOrigin.TYPED, null, false);
        }
        if (!used) {
            return Pick.NONE;
        }
        // A page that drops a dimension it had is broken, even if justETF has it; a first link or a switch to another
        // page replaces the weights, as the user asked.
        if (sameLink && origin == ExposureOrigin.PAGE && !kept.isEmpty()) {
            throw new ExposureFetchException(
                    "The page no longer has " + dimension.name().toLowerCase(Locale.ROOT) + " weights");
        }
        Optional<List<InstrumentExposure>> filled = justEtfRows(id, dimension, fromJustEtf);
        if (filled.isPresent()) {
            return new Pick(filled.get(), ExposureOrigin.JUSTETF, fromJustEtf.asOf(), true);
        }
        if (origin == ExposureOrigin.JUSTETF && !kept.isEmpty()) {
            // justETF could not be read this time: what it gave before stays.
            return new Pick(kept, ExposureOrigin.JUSTETF, null, false);
        }
        return Pick.NONE;
    }

    /** The page's weights as rows, or a fetch error when they do not pass the validation of typed ones. */
    private static List<InstrumentExposure> validated(
            Long id, ExposureDimension dimension, Map<String, BigDecimal> weights) {
        try {
            return parse(id, dimension, asWeights(weights), known(dimension));
        } catch (BadRequestException e) {
            if (e.getCode() == ErrorCode.EXPOSURE_KEY || e.getCode() == ErrorCode.EXPOSURE_TOTAL) {
                throw new ExposureFetchException("The page's weights are not valid: " + e.getMessage());
            }
            throw e;
        }
    }

    /** justETF's weights as rows; empty when it gave none, had a problem or they do not validate (it only fills). */
    private static Optional<List<InstrumentExposure>> justEtfRows(
            Long id, ExposureDimension dimension, FetchedExposure.Dimension fromJustEtf) {
        if (fromJustEtf == null
                || fromJustEtf.problem() != null
                || fromJustEtf.weights().isEmpty()) {
            return Optional.empty();
        }
        try {
            List<InstrumentExposure> rows =
                    parse(id, dimension, asWeights(ExposureWeights.normalize(fromJustEtf.weights())), known(dimension));
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows);
        } catch (BadRequestException e) {
            return Optional.empty();
        }
    }

    private static Predicate<String> known(ExposureDimension dimension) {
        return dimension == ExposureDimension.COUNTRY ? CountryInfo::isCountry : SECTORS::contains;
    }

    private static Map<String, BigDecimal> usable(FetchedExposure.Dimension dimension) {
        if (dimension.problem() != null) {
            throw new ExposureFetchException(dimension.problem());
        }
        return ExposureWeights.normalize(dimension.weights());
    }

    private static List<ExposureWeight> asWeights(Map<String, BigDecimal> weights) {
        return weights.entrySet().stream()
                .map(e -> new ExposureWeight(e.getKey(), e.getValue()))
                .toList();
    }

    /** Rows as {@code DIMENSION:KEY → weight}, comparable whatever the scale. */
    private static Map<String, BigDecimal> keyed(List<InstrumentExposure> rows) {
        return rows.stream()
                .collect(Collectors.toMap(
                        r -> r.getDimension() + ":" + r.getKey(),
                        r -> r.getWeight().stripTrailingZeros()));
    }

    private static LocalDate older(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || a.isBefore(b) ? a : b;
    }

    private static String truncate(String error) {
        String text = Objects.requireNonNullElse(error, "Unknown error");
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH - 1) + "…";
    }

    private static SourceRef storedRef(Instrument instrument) {
        return instrument.getExposureSourceIssuer() == null
                ? null
                : new SourceRef(
                        instrument.getExposureSourceIssuer(),
                        instrument.getExposureSourceProduct(),
                        instrument.getExposureSourceSlug());
    }

    private Instrument lock(Long instrumentId) {
        return instruments
                .findByIdForUpdate(instrumentId)
                .orElseThrow(() -> new NotFoundException("Instrument not found"));
    }

    private static List<InstrumentExposure> parse(
            Long instrumentId, ExposureDimension dimension, List<ExposureWeight> weights, Predicate<String> known) {
        List<InstrumentExposure> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < weights.size(); i++) {
            String key = weights.get(i).key().trim().toUpperCase(Locale.ROOT);
            if (!known.test(key)) {
                throw keyProblem(
                        dimension, i, key, "Unknown " + dimension.name().toLowerCase(Locale.ROOT) + " " + key);
            }
            if (!seen.add(key)) {
                throw keyProblem(
                        dimension, i, key, "Repeated " + dimension.name().toLowerCase(Locale.ROOT) + " " + key);
            }
            total = total.add(weights.get(i).weight());
            rows.add(new InstrumentExposure(
                    instrumentId, dimension, key, weights.get(i).weight()));
        }
        if (total.compareTo(MAX_TOTAL) > 0) {
            throw new BadRequestException(
                    ErrorCode.EXPOSURE_TOTAL,
                    "The " + dimension.name().toLowerCase(Locale.ROOT) + " weights add up to "
                            + total.stripTrailingZeros().toPlainString() + "%, more than 100%",
                    Map.of("dimension", dimension.name(), "total", total));
        }
        return rows;
    }

    private static BadRequestException keyProblem(ExposureDimension dimension, int index, String key, String message) {
        return new BadRequestException(
                ErrorCode.EXPOSURE_KEY, message, Map.of("dimension", dimension.name(), "index", index, "key", key));
    }

    private static ExposureResponse toResponse(Instrument instrument, List<InstrumentExposure> rows) {
        return new ExposureResponse(
                instrument.getId(),
                instrument.getExposureUpdatedAt(),
                weights(rows, ExposureDimension.COUNTRY),
                weights(rows, ExposureDimension.SECTOR),
                source(instrument),
                instrument.getExposureCountryOrigin(),
                instrument.getExposureSectorOrigin(),
                instrument.getExposureCountryOrigin() == ExposureOrigin.JUSTETF
                                || instrument.getExposureSectorOrigin() == ExposureOrigin.JUSTETF
                                || readByIsin(instrument)
                        ? JustEtfExposureSource.urlOf(JustEtfExposureSource.refOf(instrument.getIsin()))
                                .map(Object::toString)
                                .orElse(null)
                        : null,
                readByIsin(instrument)
                        ? new ExposureAutomaticResponse(
                                instrument.getExposureAsOf(),
                                instrument.getExposureFetchedAt(),
                                instrument.getExposureFetchError())
                        : null);
    }

    private static boolean readByIsin(Instrument instrument) {
        return instrument.getExposureSourceIssuer() == null && readByIsin(instrument.getAssetClass());
    }

    private static ExposureSourceResponse source(Instrument instrument) {
        SourceRef ref = storedRef(instrument);
        if (ref == null) {
            return null;
        }
        return new ExposureSourceResponse(
                ExposureSource.canonicalUrl(ref).map(Object::toString).orElse(null),
                ref.issuer(),
                instrument.getExposureAsOf(),
                instrument.getExposureFetchedAt(),
                instrument.getExposureFetchError());
    }

    /** Weights with 2 decimals (they are typed with at most 2), heaviest first, then by key. */
    private static List<ExposureWeight> weights(List<InstrumentExposure> rows, ExposureDimension dimension) {
        return rows.stream()
                .filter(r -> r.getDimension() == dimension)
                .sorted(Comparator.comparing(InstrumentExposure::getWeight)
                        .reversed()
                        .thenComparing(InstrumentExposure::getKey))
                .map(r -> new ExposureWeight(r.getKey(), r.getWeight().setScale(2, RoundingMode.HALF_EVEN)))
                .toList();
    }
}
