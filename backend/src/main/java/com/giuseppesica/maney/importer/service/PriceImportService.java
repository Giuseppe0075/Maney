package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.PriceImportInstrument;
import com.giuseppesica.maney.importer.dto.PriceImportReport;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository.StoredClose;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts;
import com.giuseppesica.maney.marketdata.model.PriceSource;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Imports a manual price history ({@code isin,date,close[,currency]}) as {@code MANUAL} daily closes. Prices belong to
 * the global instrument catalog, so they are not scoped to the user. A {@code PROVIDER} or {@code HISTORY} close of the
 * same day is replaced; a {@code MANUAL} or {@code SHEET} close is kept unless {@code overwrite}. Today's close (Europe/Rome) is
 * never written: it follows the live quote. All or nothing: a dry run, or a real import with any row error, rolls
 * everything back.
 */
@Service
public class PriceImportService {

    static final int MAX_CHARS = 10_000_000;
    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    private final InstrumentRepository instruments;
    private final InstrumentPriceDailyRepository dailyPrices;
    private final MarketDataUpserts upserts;
    private final Clock clock;

    public PriceImportService(
            InstrumentRepository instruments,
            InstrumentPriceDailyRepository dailyPrices,
            MarketDataUpserts upserts,
            Clock clock) {
        this.instruments = instruments;
        this.dailyPrices = dailyPrices;
        this.upserts = upserts;
        this.clock = clock;
    }

    @Transactional
    public PriceImportReport importPrices(String csv, boolean dryRun, boolean overwrite) {
        if (csv == null || csv.isBlank()) {
            throw new BadRequestException("The file is empty");
        }
        if (csv.length() > MAX_CHARS) {
            throw new BadRequestException("The file is too large (at most 10 MB)");
        }
        PriceCsvParser.Result parsed = PriceCsvParser.parse(csv);
        List<RowIssue> errors = new ArrayList<>(parsed.errors());
        List<RowIssue> warnings = new ArrayList<>();
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));

        Map<String, Optional<Instrument>> byIsin = new HashMap<>();
        Map<Long, Instrument> used = new LinkedHashMap<>();
        Map<Long, List<InstrumentPriceDaily>> closes = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        Set<String> currencyWarned = new HashSet<>();
        for (PriceCsvParser.Row row : parsed.rows()) {
            Instrument instrument =
                    byIsin.computeIfAbsent(row.isin(), instruments::findByIsin).orElse(null);
            if (instrument == null) {
                errors.add(new RowIssue(row.row(), "No instrument has the ISIN " + row.isin() + ": add it first"));
                continue;
            }
            if (!row.date().isBefore(today)) {
                errors.add(new RowIssue(
                        row.row(),
                        "The date " + row.date() + " is not a past day: today's close follows the live quote"));
                continue;
            }
            if (!seen.add(row.isin() + "|" + row.date())) {
                errors.add(new RowIssue(
                        row.row(), "A previous row already has a close of " + row.isin() + " on " + row.date()));
                continue;
            }
            String currency = row.currency() != null ? row.currency() : instrument.getCurrency();
            if (!currency.equals(instrument.getCurrency()) && currencyWarned.add(row.isin() + "|" + currency)) {
                warnings.add(new RowIssue(
                        row.row(),
                        "Closes of " + row.isin() + " are in " + currency + " but the instrument is quoted in "
                                + instrument.getCurrency() + ": they are converted at the exchange rate of their day"));
            }
            InstrumentPriceDaily close =
                    new InstrumentPriceDaily(instrument.getId(), row.date(), row.close(), currency);
            close.setSource(PriceSource.MANUAL);
            used.putIfAbsent(instrument.getId(), instrument);
            closes.computeIfAbsent(instrument.getId(), id -> new ArrayList<>()).add(close);
        }

        Set<PriceSource> replaceable =
                overwrite ? EnumSet.allOf(PriceSource.class) : EnumSet.of(PriceSource.PROVIDER, PriceSource.HISTORY);
        List<InstrumentPriceDaily> toWrite = new ArrayList<>();
        List<PriceImportInstrument> summary = new ArrayList<>();
        int inserted = 0;
        int replaced = 0;
        int skipped = 0;
        for (Map.Entry<Long, List<InstrumentPriceDaily>> entry : closes.entrySet()) {
            List<InstrumentPriceDaily> list = entry.getValue();
            LocalDate from = list.stream()
                    .map(InstrumentPriceDaily::getPriceDate)
                    .min(Comparator.naturalOrder())
                    .orElseThrow();
            LocalDate to = list.stream()
                    .map(InstrumentPriceDaily::getPriceDate)
                    .max(Comparator.naturalOrder())
                    .orElseThrow();
            Map<LocalDate, PriceSource> stored = dailyPrices.findStoredCloses(entry.getKey(), from, to).stream()
                    .collect(Collectors.toMap(StoredClose::getPriceDate, StoredClose::getSource));
            for (InstrumentPriceDaily close : list) {
                PriceSource existing = stored.get(close.getPriceDate());
                if (existing == null) {
                    inserted++;
                    toWrite.add(close);
                } else if (replaceable.contains(existing)) {
                    replaced++;
                    toWrite.add(close);
                } else {
                    skipped++;
                }
            }
            Instrument instrument = used.get(entry.getKey());
            summary.add(new PriceImportInstrument(instrument.getIsin(), instrument.getName(), from, to, list.size()));
        }
        summary.sort(Comparator.comparing(PriceImportInstrument::name, String.CASE_INSENSITIVE_ORDER));

        if (errors.isEmpty()) {
            upserts.upsertImportedCloses(toWrite, replaceable);
        }
        if (!dryRun && !errors.isEmpty()) {
            throw new BadRequestException(
                    errors.size() + " rows have errors: check them with a dry run, fix the file and import again");
        }
        if (dryRun) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        errors.sort(Comparator.comparingLong(RowIssue::row));
        return new PriceImportReport(dryRun, parsed.rowsRead(), inserted, replaced, skipped, summary, errors, warnings);
    }
}
