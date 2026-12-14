package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.dto.ExposureRequest;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureWeight;
import com.giuseppesica.maney.marketdata.model.ExposureDimension;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentExposure;
import com.giuseppesica.maney.marketdata.model.InstrumentExposureRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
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
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Country and sector weights of the instruments (docs/phase-7-analysis.md). Global like the instruments: any logged-in
 * user may read and edit them.
 */
@Service
@Transactional
public class ExposureService {

    /** Factsheets round, so a dimension may add up to a little more than 100. */
    public static final BigDecimal MAX_TOTAL = new BigDecimal("100.05");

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
        Instrument instrument = instruments
                .findByIdForUpdate(instrumentId)
                .orElseThrow(() -> new NotFoundException("Instrument not found"));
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
                weights(rows, ExposureDimension.SECTOR));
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
