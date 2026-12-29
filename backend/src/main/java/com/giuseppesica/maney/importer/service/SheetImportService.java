package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.AccountTotal;
import com.giuseppesica.maney.importer.dto.CategoryCount;
import com.giuseppesica.maney.importer.dto.ImportReport;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.AccountType;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.CategoryRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.ledger.service.TagService;
import com.giuseppesica.maney.ledger.service.TransactionDraft;
import com.giuseppesica.maney.ledger.service.TransactionService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports historical movements from a CSV (docs/historical-csv-import.md). Missing accounts and categories are created (accounts as EUR checking
 * accounts, to be adjusted afterwards). Each row gets an import key, so importing the same file again only adds
 * rows that were not imported yet. A real import is all-or-nothing and is refused if any row has an error.
 */
@Service
public class SheetImportService {

    static final int MAX_CHARS = 5_000_000;

    private final AccountRepository accounts;
    private final CategoryRepository categories;
    private final TransactionRepository transactions;
    private final PostingRepository postings;
    private final TransactionService transactionService;
    private final TagService tagService;

    public SheetImportService(
            AccountRepository accounts,
            CategoryRepository categories,
            TransactionRepository transactions,
            PostingRepository postings,
            TransactionService transactionService,
            TagService tagService) {
        this.accounts = accounts;
        this.categories = categories;
        this.transactions = transactions;
        this.postings = postings;
        this.transactionService = transactionService;
        this.tagService = tagService;
    }

    @Transactional
    public ImportReport importMovements(Long userId, String csv, boolean dryRun) {
        return importMovements(userId, csv, dryRun, Set.of());
    }

    /**
     * {@code skipCategories}: labels such as "Investimenti PAC" or "Investimenti › PAC" whose rows are left out, for
     * movements that another import books (the trades of "Log Transazioni" pay for the PAC purchases).
     */
    @Transactional
    public ImportReport importMovements(Long userId, String csv, boolean dryRun, Set<String> skipCategories) {
        if (csv == null || csv.isBlank()) {
            throw new BadRequestException("The file is empty");
        }
        if (csv.length() > MAX_CHARS) {
            throw new BadRequestException("The file is too large (at most 5 MB)");
        }
        SheetCsvParser.Result parsed = SheetCsvParser.parse(csv, skipCategories);
        if (!dryRun && !parsed.errors().isEmpty()) {
            throw rowsWithErrors(parsed.errors().size());
        }
        Run run = new Run(userId, dryRun);
        List<SheetRow> rows = parsed.rows().stream()
                // Oldest first, so same-day rows keep their order (the sheet lists the newest at the top).
                .sorted(Comparator.comparing(SheetRow::date).thenComparing(SheetRow::row, Comparator.reverseOrder()))
                .toList();
        run.errors.addAll(parsed.errors());
        run.warnings.addAll(parsed.warnings());
        for (SheetRow row : rows) {
            run.importRow(row);
        }
        if (!dryRun && run.errors.size() > parsed.errors().size()) {
            throw rowsWithErrors(run.errors.size());
        }
        return run.report(parsed.rows().size() + parsed.errors().size() + parsed.skipped(), parsed);
    }

    private static BadRequestException rowsWithErrors(int count) {
        return new BadRequestException(
                count + " rows have errors: check them with a dry run, fix them in the file and import again");
    }

    /** State of one import: the user's accounts, categories and tags as they grow while rows are read. */
    private final class Run {

        final Long userId;
        final boolean dryRun;
        final Map<String, Account> accountsByName = new HashMap<>();
        final Map<String, Category> topByName = new HashMap<>();
        final Map<String, Map<String, Category>> subsByTopName = new HashMap<>();
        final Set<String> existingKeys;
        /** The accounts that had movements before this import: their balance already starts from somewhere. */
        final Set<Long> movedAccounts = new HashSet<>();

        final Set<String> opened = new HashSet<>();
        final Map<String, Integer> occurrences = new HashMap<>();
        final Map<String, Tag> tagIndex;
        final List<String> newAccounts = new ArrayList<>();
        final List<String> newCategories = new ArrayList<>();
        final Map<String, BigDecimal> totals = new LinkedHashMap<>();
        final List<RowIssue> errors = new ArrayList<>();
        final List<RowIssue> warnings = new ArrayList<>();
        int imported;
        int duplicates;
        LocalDate first;
        LocalDate last;

        Run(Long userId, boolean dryRun) {
            this.userId = userId;
            this.dryRun = dryRun;
            accounts.findByUserIdOrderByArchivedAscNameAsc(userId)
                    .forEach(a -> accountsByName.put(key(a.getName()), a));
            for (Category c : categories.findByUserId(userId)) {
                if (c.isTopLevel()) {
                    topByName.putIfAbsent(key(c.getName()), c);
                } else {
                    subsOf(c.getParent().getName()).putIfAbsent(key(c.getName()), c);
                }
            }
            existingKeys = transactions.findImportKeys(userId);
            postings.balancesByUser(userId).forEach(b -> movedAccounts.add(b.getAccountId()));
            tagIndex = dryRun ? Map.of() : tagService.index(userId);
        }

        void importRow(SheetRow row) {
            if (row.opening()) {
                importOpening(row);
                return;
            }
            String content = String.join(
                    "|",
                    row.timestamp(),
                    row.date().toString(),
                    row.amount().stripTrailingZeros().toPlainString(),
                    String.valueOf(row.from()),
                    String.valueOf(row.to()),
                    String.valueOf(row.category()),
                    String.valueOf(row.subcategory()),
                    String.valueOf(row.note()));
            // Identical rows are distinct movements: the n-th copy gets its own key.
            String importKey = sha256(content + "|" + occurrences.merge(content, 1, Integer::sum));
            if (existingKeys.contains(importKey)) {
                duplicates++;
                return;
            }

            Account from = row.from() == null ? null : account(row.from());
            Account to = row.to() == null ? null : account(row.to());
            if (notInEuro(row, from) || notInEuro(row, to)) {
                return;
            }
            TransactionKind kind = from != null && to != null
                    ? TransactionKind.TRANSFER
                    : from != null ? TransactionKind.EXPENSE : TransactionKind.INCOME;
            Boolean counted = row.tracked();
            if (!kind.canBeCounted() && Boolean.TRUE.equals(counted)) {
                warnings.add(new RowIssue(
                        row.row(), "Transfers never count as income or expense: the counted column is ignored"));
                counted = null;
            }
            TransactionDraft draft = new TransactionDraft(
                    row.date(), kind, row.amount(), from, to, category(row), row.note(), counted, Set.of(), importKey);
            Optional<String> problem = TransactionService.problemWith(draft);
            if (problem.isPresent()) {
                errors.add(new RowIssue(row.row(), problem.get()));
                return;
            }
            if (!dryRun) {
                Set<Tag> tags = tagService.resolve(userId, row.tags(), tagIndex);
                transactionService.record(
                        userId,
                        new TransactionDraft(
                                draft.date(),
                                kind,
                                draft.amount(),
                                from,
                                to,
                                draft.category(),
                                draft.note(),
                                counted,
                                tags,
                                importKey));
            }
            countIn(row, from, to);
        }

        /**
         * An account's opening balance, as an adjustment. Only once per account, whatever its amount, and never on an
         * account that already had movements: its balance would count twice.
         */
        void importOpening(SheetRow row) {
            String name = row.to() != null ? row.to() : row.from();
            if (!opened.add(key(name))) {
                errors.add(new RowIssue(row.row(), "\"" + name + "\" has more than one opening balance"));
                return;
            }
            String importKey = sha256("opening|" + key(name));
            if (existingKeys.contains(importKey)) {
                duplicates++;
                return;
            }
            Account account = account(name);
            if (notInEuro(row, account)) {
                return;
            }
            if (account.getId() != null && movedAccounts.contains(account.getId())) {
                warnings.add(new RowIssue(
                        row.row(),
                        "\"" + account.getName()
                                + "\" already has movements: its opening balance is left out, check its balance"));
                return;
            }
            Account from = row.from() == null ? null : account;
            Account to = row.to() == null ? null : account;
            if (!dryRun) {
                transactionService.record(
                        userId,
                        new TransactionDraft(
                                row.date(),
                                TransactionKind.ADJUSTMENT,
                                row.amount(),
                                from,
                                to,
                                null,
                                row.note(),
                                null,
                                Set.of(),
                                importKey));
            }
            countIn(row, from, to);
        }

        boolean notInEuro(SheetRow row, Account account) {
            if (account == null || "EUR".equals(account.getCurrency())) {
                return false;
            }
            errors.add(new RowIssue(
                    row.row(),
                    "The account \"" + account.getName() + "\" is in " + account.getCurrency()
                            + ": only EUR amounts can be imported"));
            return true;
        }

        void countIn(SheetRow row, Account from, Account to) {
            if (from != null) {
                totals.merge(from.getName(), row.amount().negate(), BigDecimal::add);
            }
            if (to != null) {
                totals.merge(to.getName(), row.amount(), BigDecimal::add);
            }
            imported++;
            first = first == null || row.date().isBefore(first) ? row.date() : first;
            last = last == null || row.date().isAfter(last) ? row.date() : last;
        }

        Account account(String name) {
            return accountsByName.computeIfAbsent(key(name), k -> {
                String lower = name.toLowerCase(Locale.ROOT);
                AccountType type =
                        lower.contains("contanti") || lower.contains("cash") ? AccountType.CASH : AccountType.CHECKING;
                Account account = new Account(userId, name, type, "EUR");
                newAccounts.add(name);
                return dryRun ? account : accounts.save(account);
            });
        }

        Category category(SheetRow row) {
            if (row.category() == null) {
                return null;
            }
            CategoryLabel label = CategoryLabel.parse(row.category());
            Category top = topByName.computeIfAbsent(key(label.name()), k -> {
                newCategories.add(row.category());
                return save(new Category(userId, label.name(), label.emoji(), null));
            });
            if (row.subcategory() == null) {
                return top;
            }
            return subsOf(top.getName()).computeIfAbsent(key(row.subcategory()), k -> {
                newCategories.add(row.category() + " › " + row.subcategory());
                return save(new Category(userId, row.subcategory(), null, top));
            });
        }

        Map<String, Category> subsOf(String topName) {
            return subsByTopName.computeIfAbsent(key(topName), k -> new HashMap<>());
        }

        Category save(Category category) {
            return dryRun ? category : categories.save(category);
        }

        ImportReport report(int rowsRead, SheetCsvParser.Result parsed) {
            List<AccountTotal> accountTotals = totals.entrySet().stream()
                    .map(e -> new AccountTotal(e.getKey(), Money.display(e.getValue(), "EUR")))
                    .sorted(Comparator.comparing(AccountTotal::account, String.CASE_INSENSITIVE_ORDER))
                    .toList();
            return new ImportReport(
                    dryRun,
                    rowsRead,
                    imported,
                    duplicates,
                    parsed.skipped(),
                    first,
                    last,
                    newAccounts,
                    newCategories,
                    accountTotals,
                    errors.stream()
                            .sorted(Comparator.comparingLong(RowIssue::row))
                            .toList(),
                    warnings.stream()
                            .sorted(Comparator.comparingLong(RowIssue::row))
                            .toList(),
                    parsed.categories().entrySet().stream()
                            .map(e -> new CategoryCount(e.getKey(), e.getValue()))
                            .toList());
        }
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    public static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
