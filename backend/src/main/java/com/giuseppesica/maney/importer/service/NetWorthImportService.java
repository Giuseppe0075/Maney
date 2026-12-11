package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.LiquidityComparison;
import com.giuseppesica.maney.importer.dto.NetWorthColumn;
import com.giuseppesica.maney.importer.dto.NetWorthImportReport;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.service.PositionCalculator;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository.StoredClose;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts;
import com.giuseppesica.maney.marketdata.model.PriceSource;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.model.NetWorthReference;
import com.giuseppesica.maney.reporting.model.NetWorthReferenceRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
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
 * Imports the sheet's "Storico Patrimonio" tab: each past month's figures become the user's
 * {@code net_worth_reference}, and each instrument's month-end value becomes a {@code SHEET} daily close (value /
 * quantity held at the month's last day, from the user's trades). Closes belong to the global instrument catalog: a
 * {@code PROVIDER} or {@code SHEET} close of that day is replaced, a {@code MANUAL} one is kept. All or nothing: a dry
 * run, or a real import with any error, rolls everything back.
 */
@Service
public class NetWorthImportService {

    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");
    private static final int CLOSE_SCALE = 6;
    private static final BigDecimal MAX_CLOSE = new BigDecimal("1E13");
    private static final Set<PriceSource> REPLACEABLE = EnumSet.of(PriceSource.PROVIDER, PriceSource.SHEET);

    private final TradeRepository trades;
    private final NetWorthReferenceRepository references;
    private final InstrumentPriceDailyRepository dailyPrices;
    private final MarketDataUpserts upserts;
    private final PriceService priceService;
    private final EntityManager entityManager;
    private final Clock clock;

    public NetWorthImportService(
            TradeRepository trades,
            NetWorthReferenceRepository references,
            InstrumentPriceDailyRepository dailyPrices,
            MarketDataUpserts upserts,
            PriceService priceService,
            EntityManager entityManager,
            Clock clock) {
        this.trades = trades;
        this.references = references;
        this.dailyPrices = dailyPrices;
        this.upserts = upserts;
        this.priceService = priceService;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    private record DatedMovement(LocalDate date, Movement movement) {}

    @Transactional
    public NetWorthImportReport importNetWorth(Long userId, String csv, boolean dryRun) {
        if (csv == null || csv.isBlank()) {
            throw new BadRequestException("The file is empty");
        }
        if (csv.length() > SheetImportService.MAX_CHARS) {
            throw new BadRequestException("The file is too large (at most 5 MB)");
        }
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));
        NetWorthSheetParser.Result parsed = NetWorthSheetParser.parse(csv, YearMonth.from(today));
        List<RowIssue> errors = new ArrayList<>(parsed.errors());
        List<RowIssue> warnings = new ArrayList<>(parsed.warnings());
        List<NetWorthSheetParser.Month> months = parsed.months();

        // The instruments the user has traded, with their trades in the order they apply.
        Map<Long, Instrument> traded = new LinkedHashMap<>();
        Map<Long, List<DatedMovement>> history = new HashMap<>();
        for (Trade t : trades.findAllByUserId(userId)) {
            traded.putIfAbsent(t.getInstrument().getId(), t.getInstrument());
            history.computeIfAbsent(t.getInstrument().getId(), id -> new ArrayList<>())
                    .add(new DatedMovement(
                            t.getTransaction().getOccurredOn(),
                            new Movement(t.getSide(), t.getQuantity(), t.getAmount(), t.getFees(), t.getTaxes())));
        }

        Map<Integer, Instrument> byColumn = matchColumns(parsed.columns(), months, traded, errors, warnings);
        List<NetWorthColumn> matched = new ArrayList<>();
        byColumn.forEach((column, instrument) -> matched.add(
                new NetWorthColumn(parsed.columns().get(column), instrument.getId(), instrument.getName())));

        // Month-end closes, by instrument.
        Map<Long, List<InstrumentPriceDaily>> closes = new LinkedHashMap<>();
        for (NetWorthSheetParser.Month month : months) {
            LocalDate end = month.month().atEndOfMonth();
            for (Map.Entry<Integer, Instrument> entry : byColumn.entrySet()) {
                String column = parsed.columns().get(entry.getKey());
                BigDecimal value = month.values().get(entry.getKey());
                if (value.signum() < 0) {
                    warnings.add(new RowIssue(month.row(), "\"" + column + "\" is negative: ignored"));
                }
                if (value.signum() <= 0) {
                    continue;
                }
                Instrument instrument = entry.getValue();
                BigDecimal quantity = quantityAt(history.get(instrument.getId()), end);
                if (quantity.signum() <= 0) {
                    warnings.add(new RowIssue(
                            month.row(),
                            "\"%s\" is worth %s in %s, but your trades hold none on %s: no price stored"
                                    .formatted(column, value.toPlainString(), format(month.month()), end)));
                    continue;
                }
                BigDecimal close = value.divide(quantity, CLOSE_SCALE, RoundingMode.HALF_EVEN);
                if (close.signum() <= 0 || close.compareTo(MAX_CLOSE) >= 0) {
                    warnings.add(new RowIssue(
                            month.row(),
                            "\"%s\": %s / %s is not a usable price: no price stored"
                                    .formatted(column, value.toPlainString(), quantity.toPlainString())));
                    continue;
                }
                InstrumentPriceDaily daily = new InstrumentPriceDaily(instrument.getId(), end, close, "EUR");
                daily.setSource(PriceSource.SHEET);
                closes.computeIfAbsent(instrument.getId(), id -> new ArrayList<>())
                        .add(daily);
            }
        }

        // A manual close of the same day wins over the sheet's.
        List<InstrumentPriceDaily> toWrite = new ArrayList<>();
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
            int kept = 0;
            for (InstrumentPriceDaily close : list) {
                PriceSource existing = stored.get(close.getPriceDate());
                if (existing == null || REPLACEABLE.contains(existing)) {
                    toWrite.add(close);
                } else {
                    kept++;
                }
            }
            if (kept > 0) {
                warnings.add(new RowIssue(
                        0,
                        "%d month-end prices of \"%s\" were not stored: a manual price exists on those days"
                                .formatted(kept, traded.get(entry.getKey()).getName())));
            }
        }

        if (errors.isEmpty()) {
            for (NetWorthSheetParser.Month month : months) {
                LocalDate first = month.month().atDay(1);
                NetWorthReference reference = references
                        .findByUserIdAndMonth(userId, first)
                        .orElseGet(() -> new NetWorthReference(userId, first));
                reference.set(month.liquidity(), month.investments(), month.invested(), month.total());
                references.save(reference);
            }
            upserts.upsertImportedCloses(toWrite, REPLACEABLE);
        }
        if (!dryRun && !errors.isEmpty()) {
            throw new BadRequestException(errors.size()
                    + " problems in the file: check them with a dry run, fix them in the sheet and import again");
        }
        if (dryRun) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }

        List<LiquidityComparison> comparison = new ArrayList<>();
        for (NetWorthSheetParser.Month month : months) {
            BigDecimal sheet = month.liquidity().setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal maney = liquidityAt(userId, month.month().atEndOfMonth()).orElse(null);
            comparison.add(
                    new LiquidityComparison(month.month(), sheet, maney, maney == null ? null : maney.subtract(sheet)));
        }
        comparison.sort(Comparator.comparing(LiquidityComparison::month));
        errors.sort(Comparator.comparingLong(RowIssue::row));
        warnings.sort(Comparator.comparingLong(RowIssue::row));
        return new NetWorthImportReport(
                dryRun,
                parsed.monthsRead(),
                months.stream()
                        .map(NetWorthSheetParser.Month::month)
                        .min(Comparator.naturalOrder())
                        .orElse(null),
                months.stream()
                        .map(NetWorthSheetParser.Month::month)
                        .max(Comparator.naturalOrder())
                        .orElse(null),
                toWrite.size(),
                months.size(),
                matched,
                comparison,
                errors,
                warnings);
    }

    /**
     * Matches each instrument column to an instrument the user has traded: by exact name, then case-insensitively. An
     * unmatched column is ignored with a warning when all its values are 0, and is an error otherwise.
     */
    private static Map<Integer, Instrument> matchColumns(
            List<String> columns,
            List<NetWorthSheetParser.Month> months,
            Map<Long, Instrument> traded,
            List<RowIssue> errors,
            List<RowIssue> warnings) {
        Map<Integer, Instrument> byColumn = new LinkedHashMap<>();
        Map<Long, String> columnOf = new HashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            String column = columns.get(i);
            List<Instrument> exact = traded.values().stream()
                    .filter(instrument -> instrument.getName().equals(column))
                    .toList();
            List<Instrument> candidates = !exact.isEmpty()
                    ? exact
                    : traded.values().stream()
                            .filter(instrument -> instrument.getName().trim().equalsIgnoreCase(column))
                            .toList();
            if (candidates.size() > 1) {
                errors.add(new RowIssue(
                        0,
                        "Column \"" + column + "\" matches " + candidates.size() + " of your instruments: rename"
                                + " one of them"));
                continue;
            }
            if (candidates.isEmpty()) {
                int index = i;
                boolean allZero =
                        months.stream().allMatch(m -> m.values().get(index).signum() == 0);
                if (allZero) {
                    warnings.add(new RowIssue(
                            0, "Column \"" + column + "\" matches none of your instruments and is always 0: ignored"));
                } else {
                    errors.add(new RowIssue(
                            0,
                            "Column \"" + column + "\" matches none of the instruments you have trades for: import"
                                    + " their trades first, or give the column the instrument's name"));
                }
                continue;
            }
            Instrument instrument = candidates.getFirst();
            String other = columnOf.putIfAbsent(instrument.getId(), column);
            if (other != null) {
                errors.add(new RowIssue(
                        0,
                        "Columns \"" + other + "\" and \"" + column + "\" both match \"" + instrument.getName()
                                + "\""));
                continue;
            }
            byColumn.put(i, instrument);
        }
        return byColumn;
    }

    private static BigDecimal quantityAt(List<DatedMovement> history, LocalDate date) {
        return PositionCalculator.position(history.stream()
                        .filter(m -> !m.date().isAfter(date))
                        .map(DatedMovement::movement)
                        .toList())
                .quantity();
    }

    private static String format(YearMonth month) {
        return NetWorthSheetParser.format(month);
    }

    /**
     * Maney's liquidity at the end of {@code date} in EUR, rounded to 2 decimals: every account's postings up to that
     * day (archived accounts included), converted at the rate on or before it. Empty when a non-zero balance has no
     * rate.
     *
     * <p>Stand-in for {@code reporting.service.NetWorthService.liquidityAt(Long, LocalDate)}, which is built in
     * parallel: switch to it when the branches are merged.
     */
    private Optional<BigDecimal> liquidityAt(Long userId, LocalDate date) {
        List<Object[]> balances = entityManager
                .createQuery("""
                        select a.currency, sum(p.amount) from Posting p join p.account a
                        where a.userId = :userId and p.transaction.occurredOn <= :date
                        group by a.id, a.currency""", Object[].class)
                .setParameter("userId", userId)
                .setParameter("date", date)
                .getResultList();
        BigDecimal total = BigDecimal.ZERO;
        for (Object[] balance : balances) {
            BigDecimal amount = (BigDecimal) balance[1];
            if (amount.signum() == 0) {
                continue;
            }
            Optional<BigDecimal> eur = priceService.toEur(amount, (String) balance[0], date);
            if (eur.isEmpty()) {
                return Optional.empty();
            }
            total = total.add(eur.get());
        }
        return Optional.of(total.setScale(2, RoundingMode.HALF_EVEN));
    }
}
