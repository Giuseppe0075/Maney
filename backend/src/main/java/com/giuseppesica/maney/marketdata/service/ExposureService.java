package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.dto.ExposureRequest;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureWeight;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ExposureDimension;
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
     * Replaces both dimensions and sets {@code exposure_updated_at}. 400 with {@code EXPOSURE_KEY} for an unknown or
     * repeated key (with {@code dimension}, {@code index} and {@code key}), with {@code EXPOSURE_TOTAL} for a list
     * adding up to more than {@link #MAX_TOTAL} (with {@code dimension} and {@code total}).
     */
    public ExposureResponse replace(Long instrumentId, ExposureRequest request) {
        // Locked, so two concurrent edits of the same instrument apply one after the other.
        Instrument instrument = lock(instrumentId);
        // After the lock, so a link saved meanwhile is seen.
        if (instrument.getExposureSourceIssuer() != null) {
            throw new ConflictException(
                    ErrorCode.EXPOSURE_LINKED, "The weights are read from the fund's page: unlink it to type them");
        }
        List<InstrumentExposure> rows = new ArrayList<>();
        rows.addAll(parse(instrumentId, ExposureDimension.COUNTRY, request.countries(), CountryInfo::isCountry));
        rows.addAll(parse(instrumentId, ExposureDimension.SECTOR, request.sectors(), SECTORS::contains));
        exposures.deleteByInstrumentId(instrumentId);
        exposures.saveAll(rows);
        instrument.setExposureUpdatedAt(clock.instant());
        return toResponse(instrument, rows);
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

    /** What a fetch outside any transaction needs: the ISIN and the linked page (null when none). */
    public record SourceTarget(Long instrumentId, String isin, SourceRef ref, Instant fetchedAt) {}

    /** 404 for an unknown instrument. */
    @Transactional(readOnly = true)
    public SourceTarget sourceTarget(Long instrumentId) {
        Instrument instrument =
                instruments.findById(instrumentId).orElseThrow(() -> new NotFoundException("Instrument not found"));
        return new SourceTarget(
                instrument.getId(), instrument.getIsin(), storedRef(instrument), instrument.getExposureFetchedAt());
    }

    /** Linked instruments whose last attempt was at or before {@code cutoff}. */
    @Transactional(readOnly = true)
    public List<Long> instrumentsWithSourceFetchedBefore(Instant cutoff) {
        return instruments.findIdsWithExposureSourceFetchedBefore(cutoff);
    }

    /**
     * Links the page and replaces the weights with what it says; 404 for an unknown instrument.
     *
     * @throws ExposureFetchException if the page's weights cannot be stored (nothing is saved)
     */
    public ExposureResponse linkSource(Long instrumentId, SourceRef ref, FetchedExposure fetched, Instant fetchedAt) {
        return applySource(lock(instrumentId), ref, fetched, fetchedAt);
    }

    /**
     * Replaces the weights with what the page says, if the instrument is still linked to {@code ref}; empty (nothing
     * saved) when it was unlinked, linked elsewhere or deleted since the fetch started.
     *
     * @throws ExposureFetchException if the page's weights cannot be stored (nothing is saved)
     */
    public Optional<ExposureResponse> refreshFromSource(
            Long instrumentId, SourceRef ref, FetchedExposure fetched, Instant fetchedAt) {
        return instruments
                .findByIdForUpdate(instrumentId)
                .filter(i -> ref.equals(storedRef(i)))
                .map(i -> applySource(i, ref, fetched, fetchedAt));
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

    /** Unlinks the page: the weights stay and become editable; its dates and error are cleared. */
    public ExposureResponse unlinkSource(Long instrumentId) {
        Instrument instrument = lock(instrumentId);
        instrument.setExposureSourceIssuer(null);
        instrument.setExposureSourceProduct(null);
        instrument.setExposureSourceSlug(null);
        instrument.setExposureAsOf(null);
        instrument.setExposureFetchedAt(null);
        instrument.setExposureFetchError(null);
        return toResponse(instrument, exposures.findByInstrumentId(instrumentId));
    }

    /**
     * Normalizes the page's weights and saves them with the link. Countries are always read, sectors only for equity
     * funds (others keep their asset-class sector slice). Fails, saving nothing, when a used dimension has a problem,
     * when nothing is left, when a dimension that had weights comes back empty from the same page, or when the weights
     * do not pass the same validation as typed ones.
     */
    private ExposureResponse applySource(Instrument instrument, SourceRef ref, FetchedExposure fetched, Instant at) {
        Long id = instrument.getId();
        boolean readSectors = instrument.getAssetClass() == AssetClass.EQUITY;
        Map<String, BigDecimal> countries = usable(fetched.countries());
        Map<String, BigDecimal> sectors = readSectors ? usable(fetched.sectors()) : Map.of();
        if (countries.isEmpty() && sectors.isEmpty()) {
            throw new ExposureFetchException(
                    readSectors
                            ? "The page has no country or sector weights"
                            : "The page has no country weights (only countries are read for non-equity funds)");
        }
        // Values, not entities: loaded entities would clash with the new rows of the same keys.
        List<InstrumentExposure> current = exposures.findValuesByInstrumentId(id).stream()
                .map(v -> new InstrumentExposure(id, v.dimension(), v.key(), v.weight()))
                .toList();
        // A page that drops a dimension it had is broken; a first link or a switch to another page replaces the
        // weights, typed ones included, as the user asked.
        boolean sameLink = ref.equals(storedRef(instrument));
        if (sameLink && countries.isEmpty() && has(current, ExposureDimension.COUNTRY)) {
            throw new ExposureFetchException("The page no longer has country weights");
        }
        if (sameLink && readSectors && sectors.isEmpty() && has(current, ExposureDimension.SECTOR)) {
            throw new ExposureFetchException("The page no longer has sector weights");
        }
        List<InstrumentExposure> rows = new ArrayList<>();
        try {
            rows.addAll(parse(id, ExposureDimension.COUNTRY, asWeights(countries), CountryInfo::isCountry));
            rows.addAll(parse(id, ExposureDimension.SECTOR, asWeights(sectors), SECTORS::contains));
        } catch (BadRequestException e) {
            if (e.getCode() == ErrorCode.EXPOSURE_KEY || e.getCode() == ErrorCode.EXPOSURE_TOTAL) {
                throw new ExposureFetchException("The page's weights are not valid: " + e.getMessage());
            }
            throw e;
        }
        boolean changed = !keyed(rows).equals(keyed(current));
        if (changed) {
            exposures.deleteByInstrumentId(id);
            exposures.saveAll(rows);
            instrument.setExposureUpdatedAt(at);
        }
        instrument.setExposureSourceIssuer(ref.issuer());
        instrument.setExposureSourceProduct(ref.product());
        instrument.setExposureSourceSlug(ref.slug());
        instrument.setExposureAsOf(older(
                countries.isEmpty() ? null : fetched.countries().asOf(),
                sectors.isEmpty() ? null : fetched.sectors().asOf()));
        instrument.setExposureFetchedAt(at);
        instrument.setExposureFetchError(null);
        return toResponse(instrument, changed ? rows : current);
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

    private static boolean has(List<InstrumentExposure> rows, ExposureDimension dimension) {
        return rows.stream().anyMatch(r -> r.getDimension() == dimension);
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
                source(instrument));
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
