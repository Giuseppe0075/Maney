package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.importer.dto.PositionPreview;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.importer.dto.TradeImportReport;
import com.giuseppesica.maney.investments.dto.TradeRequest;
import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.ImportedTrade;
import com.giuseppesica.maney.investments.service.Oversell;
import com.giuseppesica.maney.investments.service.PositionCalculator;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
import com.giuseppesica.maney.investments.service.TradeService;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.marketdata.dto.ValidIsin;
import com.giuseppesica.maney.marketdata.service.InstrumentService;
import com.giuseppesica.maney.marketdata.service.PriceService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Imports the sheet's "Log Transazioni" tab as trades paid from one cash account. Each instrument of the sheet is found
 * by its ISIN alone, as when adding one by hand (docs/shared-instruments.md): an instrument Maney does not have is
 * resolved and saved first, outside the import's transaction (it is shared, so it stays even after a dry run); then, in
 * the transaction, it is added to the user's list with the sheet's "Tassazione" as tax rate. The sheet's other
 * instrument columns no longer set anything. All or nothing: a dry run, or a real import with any row error, rolls the
 * trades and the new links back.
 */
@Service
public class TradeImportService {

    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");
    private static final int MAX_QUANTITY_DECIMALS = 8;

    private final TradeService tradeService;
    private final InstrumentService instrumentService;
    private final TransactionRepository transactions;
    private final AccountRepository accounts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public TradeImportService(
            TradeService tradeService,
            InstrumentService instrumentService,
            TransactionRepository transactions,
            AccountRepository accounts,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.tradeService = tradeService;
        this.instrumentService = instrumentService;
        this.transactions = transactions;
        this.accounts = accounts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Not transactional itself: the instruments are resolved first with no transaction open (the network), then
     * everything else runs in one transaction.
     */
    public TradeImportReport importTrades(Long userId, Long accountId, String csv, boolean dryRun) {
        if (csv == null || csv.isBlank()) {
            throw new BadRequestException("The file is empty");
        }
        if (csv.length() > SheetImportService.MAX_CHARS) {
            throw new BadRequestException("The file is too large (at most 5 MB)");
        }
        // Checked first, so a wrong account is refused even when every row is a duplicate. Without one the trades
        // move no money: the purchases are already expenses of the movements.
        if (accountId != null) {
            Account account = accounts.findByUserIdAndId(userId, accountId)
                    .orElseThrow(() -> new NotFoundException("Account not found"));
            if (!PriceService.BASE_CURRENCY.equals(account.getCurrency())) {
                throw new BadRequestException(ErrorCode.TRADE_CURRENCY, "Trades can only use EUR accounts for now");
            }
        }
        TradeSheetParser.Result parsed = TradeSheetParser.parse(csv);
        List<RowIssue> errors = new ArrayList<>(parsed.errors());
        List<RowIssue> warnings = new ArrayList<>(parsed.warnings());

        // Oldest first; on the same day buys before sells, then sheet order.
        List<TradeSheetParser.Trade> rows = parsed.trades().stream()
                .sorted(Comparator.comparing(TradeSheetParser.Trade::date)
                        .thenComparing(TradeSheetParser.Trade::sell)
                        .thenComparing(TradeSheetParser.Trade::row))
                .toList();

        Map<String, Long> byName = new HashMap<>();
        resolveInstruments(parsed, rows, byName, errors);

        return transaction.execute(
                status -> importResolved(userId, accountId, dryRun, parsed, rows, byName, errors, warnings, status));
    }

    private TradeImportReport importResolved(
            Long userId,
            Long accountId,
            boolean dryRun,
            TradeSheetParser.Result parsed,
            List<TradeSheetParser.Trade> rows,
            Map<String, Long> byName,
            List<RowIssue> errors,
            List<RowIssue> warnings,
            TransactionStatus status) {
        List<String> newInstruments = new ArrayList<>();
        for (Map.Entry<String, Long> entry : byName.entrySet()) {
            TradeSheetParser.Instrument listed = parsed.instruments().get(entry.getKey());
            if (instrumentService.linkIfAbsent(userId, entry.getValue(), listed.taxRate())) {
                newInstruments.add(listed.name().trim());
            }
        }
        newInstruments.sort(String.CASE_INSENSITIVE_ORDER);

        Set<String> existingKeys = transactions.findImportKeys(userId);
        Map<String, Integer> occurrences = new HashMap<>();
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));
        List<ImportedTrade> toImport = new ArrayList<>();
        List<TradeSheetParser.Trade> imported = new ArrayList<>();
        Set<Long> duplicateRows = new java.util.HashSet<>();
        for (TradeSheetParser.Trade row : rows) {
            // Identical rows are distinct trades: the n-th copy gets its own key.
            String key = SheetImportService.sha256(
                    "trade|" + row.content() + "|" + occurrences.merge(row.content(), 1, Integer::sum));
            if (existingKeys.contains(key)) {
                duplicateRows.add(row.row());
                continue;
            }
            Long instrumentId = byName.get(TradeSheetParser.key(row.instrument()));
            if (instrumentId == null) {
                continue; // its instrument has an error already
            }
            if (row.date().isAfter(today)) {
                errors.add(new RowIssue(row.row(), "The date " + row.date() + " is in the future"));
                continue;
            }
            if (row.quantity().stripTrailingZeros().scale() > MAX_QUANTITY_DECIMALS) {
                errors.add(new RowIssue(row.row(), "The quantity has more than 8 decimals"));
                continue;
            }
            toImport.add(new ImportedTrade(
                    new TradeRequest(
                            row.date(),
                            row.sell() ? TradeSide.SELL : TradeSide.BUY,
                            instrumentId,
                            accountId,
                            row.quantity(),
                            row.amount(),
                            row.fees(),
                            BigDecimal.ZERO,
                            null),
                    key));
            imported.add(row);
        }

        if (errors.isEmpty() && !toImport.isEmpty()) {
            List<Long> transactionIds = tradeService.importTrades(userId, toImport);
            Map<Long, Long> rowByTransaction = new HashMap<>();
            for (int i = 0; i < transactionIds.size(); i++) {
                rowByTransaction.put(transactionIds.get(i), imported.get(i).row());
            }
            Set<Long> touched = new java.util.TreeSet<>();
            toImport.forEach(t -> touched.add(t.request().instrumentId()));
            for (Oversell o : tradeService.oversells(userId, touched)) {
                Long row = rowByTransaction.get(o.transactionId());
                errors.add(new RowIssue(
                        row == null ? 0 : row,
                        "The sell of %s on %s exceeds the %s held at that date%s"
                                .formatted(
                                        o.quantity().toPlainString(),
                                        o.date(),
                                        o.held().toPlainString(),
                                        row == null ? " (a trade already in Maney)" : "")));
            }
        }

        if (!dryRun && !errors.isEmpty()) {
            throw new BadRequestException(errors.size()
                    + " rows have errors: check them with a dry run, fix them in the sheet and import again");
        }
        if (dryRun || !errors.isEmpty()) {
            status.setRollbackOnly();
        }
        errors.sort(Comparator.comparingLong(RowIssue::row));
        // Rows already imported are skipped, so their warnings no longer apply.
        warnings.removeIf(w -> duplicateRows.contains(w.row()));
        warnings.sort(Comparator.comparingLong(RowIssue::row));
        return new TradeImportReport(
                dryRun,
                parsed.trades().size()
                        + (int) parsed.errors().stream()
                                .filter(e -> e.row() > 0)
                                .count(),
                imported.size(),
                duplicateRows.size(),
                imported.stream()
                        .map(TradeSheetParser.Trade::date)
                        .min(Comparator.naturalOrder())
                        .orElse(null),
                imported.stream()
                        .map(TradeSheetParser.Trade::date)
                        .max(Comparator.naturalOrder())
                        .orElse(null),
                newInstruments,
                positions(imported),
                errors,
                warnings);
    }

    /**
     * Finds each used instrument by its ISIN, resolving and saving the ones Maney does not have; an ISIN no source
     * knows, or one that cannot be looked up now, is an error.
     */
    private void resolveInstruments(
            TradeSheetParser.Result parsed,
            List<TradeSheetParser.Trade> rows,
            Map<String, Long> byName,
            List<RowIssue> errors) {
        Set<String> used = new java.util.LinkedHashSet<>();
        rows.forEach(r -> used.add(TradeSheetParser.key(r.instrument())));
        for (String name : used) {
            TradeSheetParser.Instrument listed = parsed.instruments().get(name);
            if (listed == null) {
                continue; // reported by the parser
            }
            if (!ValidIsin.Validator.isValidIsin(listed.isin())) {
                errors.add(new RowIssue(
                        0, "Instrument \"" + listed.name() + "\": " + listed.isin() + " is not a valid ISIN"));
                continue;
            }
            try {
                byName.put(name, instrumentService.instrumentIdFor(listed.isin()));
            } catch (NotFoundException e) {
                errors.add(new RowIssue(
                        0,
                        "Instrument \"" + listed.name() + "\": no instrument with ISIN " + listed.isin()
                                + " was found"));
            } catch (ServiceUnavailableException e) {
                errors.add(new RowIssue(
                        0,
                        "Instrument \"" + listed.name() + "\": ISIN " + listed.isin()
                                + " could not be looked up now, try again later"));
            }
        }
    }

    private static List<PositionPreview> positions(List<TradeSheetParser.Trade> imported) {
        Map<String, List<Movement>> movements = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (TradeSheetParser.Trade t : imported) {
            String key = TradeSheetParser.key(t.instrument());
            names.putIfAbsent(key, t.instrument().trim());
            movements
                    .computeIfAbsent(key, k -> new ArrayList<>())
                    .add(new Movement(
                            t.sell() ? TradeSide.SELL : TradeSide.BUY,
                            t.quantity(),
                            t.amount(),
                            t.fees(),
                            BigDecimal.ZERO));
        }
        List<PositionPreview> result = new ArrayList<>();
        movements.forEach((key, list) -> {
            PositionCalculator.Position p = PositionCalculator.position(list);
            result.add(new PositionPreview(
                    names.get(key), p.quantity().stripTrailingZeros(), p.cost().setScale(2, RoundingMode.HALF_EVEN)));
        });
        result.sort(Comparator.comparing(PositionPreview::instrument, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
