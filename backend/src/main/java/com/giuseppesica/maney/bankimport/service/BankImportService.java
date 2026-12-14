package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.BankImportResponse;
import com.giuseppesica.maney.bankimport.dto.BankImportRowResponse;
import com.giuseppesica.maney.bankimport.dto.BankImportSummary;
import com.giuseppesica.maney.bankimport.dto.ImportCounts;
import com.giuseppesica.maney.bankimport.dto.Reconciliation;
import com.giuseppesica.maney.bankimport.dto.RowReview;
import com.giuseppesica.maney.bankimport.dto.RowReviewRequest;
import com.giuseppesica.maney.bankimport.model.BankImport;
import com.giuseppesica.maney.bankimport.model.BankImportRepository;
import com.giuseppesica.maney.bankimport.model.BankImportRow;
import com.giuseppesica.maney.bankimport.model.BankImportRowInserts;
import com.giuseppesica.maney.bankimport.model.BankImportRowRepository;
import com.giuseppesica.maney.bankimport.model.BankImportStatus;
import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.CategoryRule;
import com.giuseppesica.maney.bankimport.model.CategoryRuleRepository;
import com.giuseppesica.maney.bankimport.model.LedgerLookupRepository;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.bankimport.model.SuggestionAlternative;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.bankimport.service.RuleMatcher.MatchText;
import com.giuseppesica.maney.common.Iban;
import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.importer.service.SheetImportService;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.PostingRepository;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.ledger.service.AccountService;
import com.giuseppesica.maney.ledger.service.CategoryService;
import com.giuseppesica.maney.ledger.service.TagService;
import com.giuseppesica.maney.ledger.service.TransactionDraft;
import com.giuseppesica.maney.ledger.service.TransactionService;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bank CSV imports: upload (parse, suggest, spot duplicates), review, commit into the ledger, discard. Nothing reaches
 * the ledger before the commit, which turns every accepted row into a transaction through {@link TransactionService}
 * with {@code import_key = sha256(fingerprint)}, so the same bank row is never imported twice.
 *
 * <p>Review, commit and discard lock the import row; the commit also locks the accounts it books into, so two commits
 * touching the same accounts (e.g. both sides of a transfer) run one after the other.
 */
@Service
@Transactional
public class BankImportService {

    static final int MAX_REMEMBERED_PER_BATCH = 200;
    private static final int MAX_LISTED_ROWS = 30;
    private static final int MAX_NOTE = 255;
    private static final int MAX_FILE_NAME = 255;

    private final BankImportRepository imports;
    private final BankImportRowRepository rows;
    private final BankImportRowInserts rowInserts;
    private final LedgerLookupRepository ledger;
    private final CategoryRuleRepository rules;
    private final BankMappingService mappingService;
    private final CategoryRuleService ruleService;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final CategoryService categoryService;
    private final TransactionRepository transactions;
    private final TransactionService transactionService;
    private final TagService tagService;
    private final PostingRepository postings;
    private final ObjectProvider<JevClient> jevClient;
    private final Clock clock;

    public BankImportService(
            BankImportRepository imports,
            BankImportRowRepository rows,
            BankImportRowInserts rowInserts,
            LedgerLookupRepository ledger,
            CategoryRuleRepository rules,
            BankMappingService mappingService,
            CategoryRuleService ruleService,
            AccountRepository accounts,
            AccountService accountService,
            CategoryService categoryService,
            TransactionRepository transactions,
            TransactionService transactionService,
            TagService tagService,
            PostingRepository postings,
            ObjectProvider<JevClient> jevClient,
            Clock clock) {
        this.imports = imports;
        this.rows = rows;
        this.rowInserts = rowInserts;
        this.ledger = ledger;
        this.rules = rules;
        this.mappingService = mappingService;
        this.ruleService = ruleService;
        this.accounts = accounts;
        this.accountService = accountService;
        this.categoryService = categoryService;
        this.transactions = transactions;
        this.transactionService = transactionService;
        this.tagService = tagService;
        this.postings = postings;
        this.jevClient = jevClient;
        this.clock = clock;
    }

    // --- Upload ---

    /**
     * Reads the file with a saved mapping, a built-in format or the format detected (neither given, or {@code AUTO})
     * and stages its rows for review.
     *
     * @param content the request body, read at most 5 MB + 1 byte
     * @param declaredLength the request's Content-Length, or -1; over 5 MB is refused before reading
     */
    public BankImportResponse upload(
            Long userId,
            Long accountId,
            Long mappingId,
            BankPreset preset,
            String fileName,
            InputStream content,
            long declaredLength) {
        String text = StatementText.read(content, declaredLength);
        Account account = account(userId, accountId);
        BankMappingService.Reading reading = mappingService.resolve(userId, mappingId, preset, text);
        Statement statement = reading.adapter().read(text, account);

        List<RowError> errors = new ArrayList<>(statement.errors());
        List<StatementRow> staged = new ArrayList<>();
        for (StatementRow row : statement.rows()) {
            if (row.currency() != null && !row.currency().equals(account.getCurrency())) {
                errors.add(new RowError(
                        row.row(),
                        "The row is in " + row.currency() + " but the account is in " + account.getCurrency()));
            } else {
                staged.add(row);
            }
        }
        statementIban(userId, account, statement.accountIban()).ifPresent(errors::add);

        BankImport bankImport = new BankImport(userId, accountId);
        bankImport.setMapping(reading.snapshot());
        bankImport.setFileName(truncate(fileName, MAX_FILE_NAME));
        bankImport.setRowsRead(statement.rowsRead());
        bankImport.setRowsSkipped(statement.rowsSkipped());
        if (statement.closingBalance() != null && statement.closingDate() != null) {
            bankImport.setStatementBalance(statement.closingBalance());
            bankImport.setStatementDate(statement.closingDate());
        } else {
            closingBalance(staged).ifPresent(row -> {
                bankImport.setStatementBalance(row.balance());
                bankImport.setStatementDate(row.date());
            });
        }
        imports.save(bankImport);

        Map<String, Long> previous = new HashMap<>();
        for (BankImportRowRepository.PreviousRow p : rows.findPreviousRows(userId, accountId, bankImport.getId())) {
            if (previous.get(p.getFingerprint()) == null) {
                previous.put(p.getFingerprint(), p.getTransactionId());
            }
        }
        Set<String> importKeys = transactions.findImportKeys(userId);
        Suggester suggester = suggester(userId, account);

        Map<String, Integer> occurrences = new HashMap<>();
        List<BankImportRow> staging = new ArrayList<>(staged.size());
        List<DuplicateFinder.Row> toMatch = new ArrayList<>();
        for (StatementRow p : staged) {
            String identity = String.join(
                    "|",
                    accountId.toString(),
                    p.date().toString(),
                    p.amount().stripTrailingZeros().toPlainString(),
                    Merchant.simplify(Merchant.text(p.description(), p.counterparty())),
                    Objects.toString(p.externalId(), ""));
            // Identical rows are distinct movements: the n-th copy gets its own fingerprint.
            String fingerprint =
                    SheetImportService.sha256(identity + "|" + occurrences.merge(identity, 1, Integer::sum));

            BankImportRow row = new BankImportRow(bankImport);
            row.setRowNumber((int) p.row());
            row.setBookedOn(p.date());
            row.setAmount(p.amount());
            row.setCurrency(account.getCurrency());
            row.setDescription(p.description());
            row.setCounterparty(p.counterparty());
            row.setExternalId(p.externalId());
            row.setMerchantCategory(p.merchantCategory());
            row.setFingerprint(fingerprint);
            Suggester.Suggestion suggestion = suggester.suggest(
                    p.row(), p.description(), p.counterparty(), p.counterpartyIban(), p.amount(), p.kindHint());
            row.setKind(suggestion.kind());
            row.setCategoryId(suggestion.categoryId());
            row.setSuggestionSource(suggestion.source());
            row.setSuggestedRuleId(suggestion.ruleId());
            row.setTransferAccountId(suggestion.transferAccountId());
            row.setStatus(RowStatus.PENDING);
            if (previous.containsKey(fingerprint) || importKeys.contains(importKey(fingerprint))) {
                row.setStatus(RowStatus.DUPLICATE);
                row.setDuplicateOf(previous.get(fingerprint));
            } else {
                toMatch.add(new DuplicateFinder.Row(staging.size(), p.date(), p.amount()));
            }
            staging.add(row);
        }
        // Matched across the whole file, closest dates first.
        duplicateFinder(userId, accountId, toMatch).assign(toMatch).forEach((index, match) -> {
            BankImportRow row = staging.get(index);
            row.setDuplicateOf(match.transactionId());
            if (match.type() == DuplicateFinder.Type.OTHER_SIDE) {
                row.setStatus(RowStatus.DUPLICATE);
            }
        });
        for (Suggester.SlowRule slow : suggester.slowRules()) {
            errors.add(new RowError(
                    slow.row(),
                    "The rule \"" + slow.rule().pattern() + "\" took too long and was skipped for this file:"
                            + " simplify its regular expression",
                    true));
        }
        errors.sort(Comparator.comparingLong(RowError::row));
        bankImport.setErrors(errors);
        // One batch instead of an INSERT per row; read back with their ids.
        rowInserts.insertAll(staging);
        return toResponse(bankImport, rowsOf(bankImport), account);
    }

    /**
     * The statement's closing balance: the balance of the latest-dated row. Files list rows oldest or newest first,
     * so among rows of that date the last one in an ascending file and the first one in a descending file wins.
     */
    private static Optional<StatementRow> closingBalance(List<StatementRow> staged) {
        List<StatementRow> withBalance =
                staged.stream().filter(r -> r.balance() != null).toList();
        if (withBalance.isEmpty()) {
            return Optional.empty();
        }
        boolean descending = staged.getFirst().date().isAfter(staged.getLast().date());
        LocalDate latest = withBalance.stream()
                .map(StatementRow::date)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        List<StatementRow> onLatest =
                withBalance.stream().filter(r -> r.date().equals(latest)).toList();
        return Optional.of(descending ? onLatest.getFirst() : onLatest.getLast());
    }

    /**
     * The statement's own IBAN against the account's: saved on an account that has none (unless another of the user's
     * accounts has it), otherwise a warning when they differ. The warning (row 0: about the whole file), if any. The
     * save runs in its own transaction; losing a race with another upload or an account edit is a warning, not a
     * failed upload.
     */
    private Optional<RowError> statementIban(Long userId, Account account, String statementIban) {
        String iban = Iban.normalize(statementIban);
        if (!Iban.isValid(iban) || iban.equals(account.getIban())) {
            return Optional.empty();
        }
        if (account.getIban() != null) {
            return Optional.of(new RowError(
                    0, "This statement is for IBAN " + iban + ", the account has " + account.getIban(), true));
        }
        Optional<Account> other = accounts.findByUserIdAndIban(userId, iban);
        if (other.isPresent()) {
            return Optional.of(new RowError(
                    0,
                    "This statement is for IBAN " + iban + ", which is the IBAN of your account \""
                            + other.get().getName() + "\"",
                    true));
        }
        boolean saved;
        try {
            // Its own transaction: an IBAN set at the same time by another upload or account edit is only a warning.
            saved = accountService.adoptIban(userId, account.getId(), iban);
        } catch (DataIntegrityViolationException e) {
            saved = false;
        }
        if (!saved) {
            return Optional.of(new RowError(
                    0,
                    "The statement's IBAN " + iban + " was not saved: it was set on this or another account meanwhile",
                    true));
        }
        return Optional.of(new RowError(0, "Saved the statement's IBAN on this account", true));
    }

    private Suggester suggester(Long userId, Account account) {
        List<Suggester.Rule> ruleList = rules.findInOrder(userId).stream()
                .map(r -> new Suggester.Rule(
                        r.getId(), r.getPattern(), r.getMatch(), r.getCategory().getId(), r.getKind()))
                .toList();
        List<Suggester.HistoryEntry> history =
                ledger.findCategorizedNotes(userId, List.of(TransactionKind.EXPENSE, TransactionKind.INCOME)).stream()
                        .map(n -> new Suggester.HistoryEntry(n.getNote(), n.getCategoryId(), n.getKind()))
                        .toList();
        List<Suggester.OtherAccount> others = accounts.findByUserIdOrderByArchivedAscNameAsc(userId).stream()
                .filter(a -> !a.isArchived()
                        && !a.getId().equals(account.getId())
                        && a.getCurrency().equals(account.getCurrency()))
                .map(a -> new Suggester.OtherAccount(a.getId(), a.getName(), a.getIban()))
                .toList();
        return new Suggester(ruleList, history, others);
    }

    /**
     * The ledger postings the rows still to match could be duplicates of. A file already imported (every row a
     * fingerprint duplicate) has none to match, so it costs no ledger query.
     */
    private DuplicateFinder duplicateFinder(Long userId, Long accountId, List<DuplicateFinder.Row> toMatch) {
        if (toMatch.isEmpty()) {
            return new DuplicateFinder(List.of(), accountId);
        }
        LocalDate from = toMatch.stream()
                .map(DuplicateFinder.Row::date)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        LocalDate to = toMatch.stream()
                .map(DuplicateFinder.Row::date)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        Map<Long, Long> importedInto = new HashMap<>();
        rows.findLinked(userId).forEach(l -> importedInto.put(l.getTransactionId(), l.getAccountId()));
        List<DuplicateFinder.Candidate> candidates = ledger
                .findPostings(
                        userId, accountId, from.minusDays(DuplicateFinder.DAYS), to.plusDays(DuplicateFinder.DAYS))
                .stream()
                .map(p -> new DuplicateFinder.Candidate(
                        p.getTransactionId(),
                        p.getDate(),
                        p.getKind(),
                        p.getAmount(),
                        importedInto.get(p.getTransactionId())))
                .toList();
        return new DuplicateFinder(candidates, accountId);
    }

    // --- Read ---

    /** Newest first. */
    @Transactional(readOnly = true)
    public List<BankImportSummary> list(Long userId) {
        Map<Long, Map<RowStatus, Long>> counts = new HashMap<>();
        rows.countByStatus(userId)
                .forEach(c -> counts.computeIfAbsent(c.getImportId(), k -> new EnumMap<>(RowStatus.class))
                        .put(c.getStatus(), c.getCount()));
        return imports.findByUserIdOrderByUploadedAtDescIdDesc(userId).stream()
                .map(i -> {
                    Map<RowStatus, Long> byStatus = counts.getOrDefault(i.getId(), Map.of());
                    return new BankImportSummary(
                            i.getId(),
                            i.getAccountId(),
                            i.getFileName(),
                            i.getUploadedAt(),
                            i.getCommittedAt(),
                            i.getStatus(),
                            i.getMapping().name(),
                            i.getMapping().preset(),
                            i.getRowsRead(),
                            i.getRowsSkipped(),
                            (int) i.getErrors().stream().filter(e -> !e.warns()).count(),
                            counts(byStatus));
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public BankImportResponse get(Long userId, Long id) {
        BankImport bankImport = findOwned(userId, id);
        return toResponse(bankImport, rowsOf(bankImport), account(userId, bankImport.getAccountId()));
    }

    // --- Review ---

    /** Applies a batch of reviewed rows; see {@link RowReview}. */
    public BankImportResponse review(Long userId, Long id, RowReviewRequest request) {
        long remembered = request.rows().stream()
                .filter(r -> Boolean.TRUE.equals(r.remember()))
                .count();
        if (remembered > MAX_REMEMBERED_PER_BATCH) {
            throw new BadRequestException(
                    ErrorCode.REMEMBER_LIMIT,
                    "At most " + MAX_REMEMBERED_PER_BATCH + " rows can be remembered in one batch",
                    Map.of("maxRemembered", MAX_REMEMBERED_PER_BATCH));
        }
        BankImport bankImport = findInReview(userId, id);
        Account account = account(userId, bankImport.getAccountId());
        List<BankImportRow> all = rowsOf(bankImport);
        Map<Long, BankImportRow> byId =
                all.stream().collect(Collectors.toMap(BankImportRow::getId, Function.identity()));
        Map<Long, Category> categories = new HashMap<>();
        Map<Long, Account> otherAccounts = new HashMap<>();
        Set<Long> touched = new HashSet<>();
        List<BankImportRow> toRemember = new ArrayList<>();

        for (RowReview review : request.rows()) {
            BankImportRow row = byId.get(review.rowId());
            if (row == null) {
                throw new NotFoundException("Row not found: " + review.rowId());
            }
            TransactionKind kind = review.kind();
            requireKindFits(row, kind);
            Category category = review.categoryId() == null
                    ? null
                    : categories.computeIfAbsent(
                            review.categoryId(), categoryId -> categoryService.findOwned(userId, categoryId));
            Account other = kind != TransactionKind.TRANSFER || review.transferAccountId() == null
                    ? null
                    : otherAccounts.computeIfAbsent(review.transferAccountId(), otherId -> account(userId, otherId));
            List<String> tags = cleanTags(review.tags());
            if (review.status() == RowStatus.ACCEPTED) {
                TransactionDraft draft = draft(row, kind, account, other, category, null, Set.of(), null);
                TransactionService.problemWith(draft).ifPresent(problem -> {
                    throw rowProblem(ErrorCode.ROW_INVALID, row, problem);
                });
            }
            Long categoryId = category == null ? null : category.getId();
            Long transferAccountId = other == null ? null : other.getId();
            // A choice the user made is never replaced by Jev (docs/jev-suggestions.md, "The user's choice").
            if (row.getStatus() != review.status()
                    || row.getKind() != kind
                    || !Objects.equals(row.getCategoryId(), categoryId)
                    || !Objects.equals(row.getTransferAccountId(), transferAccountId)) {
                row.setUserDecided(true);
            }
            row.setStatus(review.status());
            row.setKind(kind);
            row.setCategoryId(categoryId);
            row.setTransferAccountId(transferAccountId);
            row.setNote(blankToNull(review.note()));
            row.setTags(tags);
            touched.add(row.getId());
            if (Boolean.TRUE.equals(review.remember())) {
                toRemember.add(row);
            }
        }

        if (!toRemember.isEmpty()) {
            // Rules loaded once, each row's texts normalized once.
            List<CategoryRule> known = ruleService.loadForRemember(userId);
            Map<Long, List<MatchText>> texts = new HashMap<>();
            for (BankImportRow row : toRemember) {
                remember(userId, row, categories.get(row.getCategoryId()), all, touched, known, texts);
            }
        }
        return toResponse(bankImport, all, account);
    }

    private static void requireKindFits(BankImportRow row, TransactionKind kind) {
        if (kind != TransactionKind.EXPENSE && kind != TransactionKind.INCOME && kind != TransactionKind.TRANSFER) {
            throw rowProblem(ErrorCode.ROW_KIND_NOT_ALLOWED, row, "a bank row is an expense, an income or a transfer");
        } else if (row.getAmount().signum() < 0 && kind == TransactionKind.INCOME) {
            throw rowProblem(
                    ErrorCode.ROW_KIND_SIGN,
                    row,
                    "money leaves the account, so it is an expense or a transfer, not an income");
        } else if (row.getAmount().signum() > 0 && kind == TransactionKind.EXPENSE) {
            throw rowProblem(
                    ErrorCode.ROW_KIND_SIGN, row, "money comes in, so it is an income or a transfer, not an expense");
        }
    }

    /**
     * Saves "merchant → category" as a rule and applies it to the import's other pending rows that have no category
     * and were not part of this batch.
     */
    private void remember(
            Long userId,
            BankImportRow row,
            Category category,
            List<BankImportRow> all,
            Set<Long> touched,
            List<CategoryRule> known,
            Map<Long, List<MatchText>> texts) {
        if (category == null || !row.getKind().canBeCounted()) {
            throw rowProblem(
                    ErrorCode.ROW_REMEMBER_NEEDS_CATEGORY,
                    row,
                    "only an expense or an income with a category can be remembered");
        }
        String merchant = Merchant.key(row.getDescription(), row.getCounterparty());
        if (merchant.isEmpty()) {
            throw rowProblem(
                    ErrorCode.ROW_REMEMBER_NO_MERCHANT, row, "the description has no merchant name to remember");
        }
        CategoryRule rule = ruleService.remember(userId, merchant, category, row.getKind(), known);
        RuleMatcher matcher = new RuleMatcher(rule.getPattern(), RuleMatch.CONTAINS);
        for (BankImportRow other : all) {
            boolean candidate = !touched.contains(other.getId())
                    && other.getStatus() == RowStatus.PENDING
                    && other.getCategoryId() == null
                    && other.getKind() == row.getKind();
            if (candidate
                    && Suggester.matches(
                            matcher,
                            texts.computeIfAbsent(
                                    other.getId(),
                                    k -> Suggester.texts(other.getDescription(), other.getCounterparty())))) {
                other.setCategoryId(category.getId());
                other.setSuggestionSource(SuggestionSource.RULE);
                other.setSuggestedRuleId(rule.getId());
            }
        }
    }

    // --- Commit and discard ---

    /**
     * Turns every accepted row into a ledger transaction, all or nothing.
     *
     * @throws ConflictException if rows are still pending, or already in the ledger
     * @throws TransfersAlreadyBookedException if accepted transfers already have their other side in the ledger:
     *     those rows are saved as duplicates (this one does not roll back) and nothing is booked
     */
    @Transactional(noRollbackFor = TransfersAlreadyBookedException.class)
    public BankImportResponse commit(Long userId, Long id) {
        BankImport bankImport = findInReview(userId, id);
        Account account = account(userId, bankImport.getAccountId());
        List<BankImportRow> all = rowsOf(bankImport);
        List<BankImportRow> pending =
                all.stream().filter(r -> r.getStatus() == RowStatus.PENDING).toList();
        if (!pending.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.IMPORT_PENDING_ROWS,
                    pending.size() + " rows are still to review: " + rowNumbers(pending),
                    Map.of("rowNumbers", rowNumberList(pending)));
        }
        List<BankImportRow> accepted = all.stream()
                .filter(r -> r.getStatus() == RowStatus.ACCEPTED)
                .sorted(Comparator.comparing(BankImportRow::getBookedOn).thenComparing(BankImportRow::getRowNumber))
                .toList();
        Set<String> importKeys = transactions.findImportKeys(userId);
        List<BankImportRow> alreadyImported = accepted.stream()
                .filter(r -> importKeys.contains(importKey(r.getFingerprint())))
                .toList();
        if (!alreadyImported.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.IMPORT_ROWS_ALREADY_IMPORTED,
                    alreadyImported.size()
                            + " accepted rows are already in the ledger (imported since this file was uploaded): skip "
                            + rowNumbers(alreadyImported),
                    Map.of("rowNumbers", rowNumberList(alreadyImported)));
        }

        Set<Long> touchedAccounts = new TreeSet<>();
        touchedAccounts.add(account.getId());
        accepted.stream()
                .filter(r -> r.getKind() == TransactionKind.TRANSFER && r.getTransferAccountId() != null)
                .forEach(r -> touchedAccounts.add(r.getTransferAccountId()));
        ledger.lockAccounts(userId, touchedAccounts);
        List<BankImportRow> booked = transfersAlreadyBooked(userId, account.getId(), accepted);
        if (!booked.isEmpty()) {
            throw new TransfersAlreadyBookedException(
                    booked.size()
                            + " accepted transfers are already in the ledger (their other side was imported or entered"
                            + " after this file was uploaded) and are now marked as duplicates: "
                            + rowNumbers(booked)
                            + ". Check them and commit again.",
                    rowNumberList(booked));
        }

        Map<String, Tag> tagIndex = tagService.index(userId);
        Map<Long, Category> categories = new HashMap<>();
        Map<Long, Account> otherAccounts = new HashMap<>();
        for (BankImportRow row : accepted) {
            Category category = row.getCategoryId() == null
                    ? null
                    : categories.computeIfAbsent(row.getCategoryId(), c -> categoryService.findOwned(userId, c));
            Account other = row.getKind() != TransactionKind.TRANSFER || row.getTransferAccountId() == null
                    ? null
                    : otherAccounts.computeIfAbsent(row.getTransferAccountId(), a -> account(userId, a));
            String note = row.getNote() != null
                    ? row.getNote()
                    : truncate(Merchant.text(row.getDescription(), row.getCounterparty()), MAX_NOTE);
            TransactionDraft draft = draft(
                    row,
                    row.getKind(),
                    account,
                    other,
                    category,
                    note,
                    tagService.resolve(userId, row.getTags(), tagIndex),
                    importKey(row.getFingerprint()));
            TransactionService.problemWith(draft).ifPresent(problem -> {
                throw rowProblem(ErrorCode.ROW_INVALID, row, problem);
            });
            LedgerTransaction transaction = transactionService.record(userId, draft);
            row.setTransactionId(transaction.getId());
        }
        countRuleHits(userId, accepted);
        bankImport.setStatus(BankImportStatus.COMMITTED);
        bankImport.setCommittedAt(clock.instant());
        return toResponse(bankImport, all, account);
    }

    /**
     * Accepted transfer rows whose other side is already a TRANSFER in the ledger: between this account and the row's
     * other account, the same signed amount on this account, at most 3 days apart. They are marked DUPLICATE with
     * {@code duplicateOf} set. A transaction the user already saw as this import's {@code duplicateOf} and accepted
     * anyway does not count.
     */
    private List<BankImportRow> transfersAlreadyBooked(Long userId, Long accountId, List<BankImportRow> accepted) {
        List<BankImportRow> transfers = accepted.stream()
                .filter(r -> r.getKind() == TransactionKind.TRANSFER && r.getTransferAccountId() != null)
                .toList();
        Set<Long> acknowledged = accepted.stream()
                .map(BankImportRow::getDuplicateOf)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<BankImportRow> booked = new ArrayList<>();
        bookedTransfers(
                        userId,
                        accountId,
                        transfers,
                        acknowledged,
                        (row, t) -> t.getOtherAccountId().equals(row.getTransferAccountId()))
                .forEach((row, t) -> {
                    row.setStatus(RowStatus.DUPLICATE);
                    row.setDuplicateOf(t.getTransactionId());
                    booked.add(row);
                });
        booked.sort(Comparator.comparingInt(BankImportRow::getRowNumber));
        return booked;
    }

    /**
     * Pairs rows with TRANSFER transactions already in the ledger on this account (one query over the rows' dates
     * plus or minus 3 days): the row's signed amount on this account, at most 3 days apart, one to one, closest first,
     * among the pairs {@code fits} accepts. Transactions in {@code excluded} are left out.
     */
    private Map<BankImportRow, LedgerLookupRepository.TransferPosting> bookedTransfers(
            Long userId,
            Long accountId,
            List<BankImportRow> candidates,
            Set<Long> excluded,
            BiPredicate<BankImportRow, LedgerLookupRepository.TransferPosting> fits) {
        if (candidates.isEmpty()) {
            return Map.of();
        }
        LocalDate from = candidates.stream()
                .map(BankImportRow::getBookedOn)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        LocalDate to = candidates.stream()
                .map(BankImportRow::getBookedOn)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        List<LedgerLookupRepository.TransferPosting> existing = ledger
                .findTransfers(
                        userId, accountId, from.minusDays(DuplicateFinder.DAYS), to.plusDays(DuplicateFinder.DAYS))
                .stream()
                .filter(t -> !excluded.contains(t.getTransactionId()))
                .toList();
        if (existing.isEmpty()) {
            return Map.of();
        }
        List<DuplicateFinder.Row> keys = new ArrayList<>();
        for (int n = 0; n < candidates.size(); n++) {
            keys.add(new DuplicateFinder.Row(
                    n, candidates.get(n).getBookedOn(), candidates.get(n).getAmount()));
        }
        Map<BankImportRow, LedgerLookupRepository.TransferPosting> result = new HashMap<>();
        DuplicateFinder.closest(
                        keys,
                        existing,
                        LedgerLookupRepository.TransferPosting::getDate,
                        LedgerLookupRepository.TransferPosting::getAmount,
                        LedgerLookupRepository.TransferPosting::getTransactionId,
                        (key, t) -> fits.test(candidates.get(key.index()), t))
                .forEach((index, t) -> result.put(candidates.get(index), t));
        return result;
    }

    /** A rule's suggestion that was kept counts as a hit. */
    private void countRuleHits(Long userId, List<BankImportRow> accepted) {
        Map<Long, Optional<CategoryRule>> byId = new HashMap<>();
        for (BankImportRow row : accepted) {
            if (row.getSuggestedRuleId() == null || row.getCategoryId() == null) {
                continue;
            }
            byId.computeIfAbsent(row.getSuggestedRuleId(), ruleId -> rules.findByUserIdAndId(userId, ruleId))
                    .filter(rule -> rule.getCategory().getId().equals(row.getCategoryId()))
                    .ifPresent(rule -> {
                        rule.setHits(rule.getHits() + 1);
                        rule.setLastUsedAt(clock.instant());
                    });
        }
    }

    /** Throws an import in review away; its rows are deleted. */
    public void discard(Long userId, Long id) {
        BankImport bankImport = findInReview(userId, id);
        rows.deleteByImportId(bankImport.getId());
        bankImport.setStatus(BankImportStatus.DISCARDED);
    }

    // --- Helpers ---

    /** {@code amount} is the row's: negative takes money out of {@code account}. */
    private static TransactionDraft draft(
            BankImportRow row,
            TransactionKind kind,
            Account account,
            Account other,
            Category category,
            String note,
            Set<Tag> tags,
            String importKey) {
        boolean out = row.getAmount().signum() < 0;
        Account counterpart = kind == TransactionKind.TRANSFER ? other : null;
        return new TransactionDraft(
                row.getBookedOn(),
                kind,
                row.getAmount().abs(),
                out ? account : counterpart,
                out ? counterpart : account,
                category,
                note,
                null,
                tags,
                importKey);
    }

    static String importKey(String fingerprint) {
        return SheetImportService.sha256(fingerprint);
    }

    private BankImport findOwned(Long userId, Long id) {
        return imports.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Import not found"));
    }

    /** Locks the import until the transaction ends, so review, commit and discard of one import never overlap. */
    private BankImport findInReview(Long userId, Long id) {
        BankImport bankImport =
                imports.findForUpdate(userId, id).orElseThrow(() -> new NotFoundException("Import not found"));
        if (bankImport.getStatus() != BankImportStatus.REVIEW) {
            throw new ConflictException(
                    ErrorCode.IMPORT_NOT_OPEN,
                    "The import is " + bankImport.getStatus().name().toLowerCase(Locale.ROOT)
                            + ": only an import in review can be changed",
                    Map.of("importStatus", bankImport.getStatus().name()));
        }
        return bankImport;
    }

    private List<BankImportRow> rowsOf(BankImport bankImport) {
        return rows.findByBankImportIdOrderByRowNumberAscIdAsc(bankImport.getId());
    }

    private Account account(Long userId, Long id) {
        return accounts.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    private BankImportResponse toResponse(BankImport i, List<BankImportRow> rowList, Account account) {
        Map<RowStatus, Long> byStatus = rowList.stream()
                .collect(Collectors.groupingBy(
                        BankImportRow::getStatus, () -> new EnumMap<>(RowStatus.class), Collectors.counting()));
        Map<Long, Long> booked = bookedOtherSides(i, rowList);
        Map<Long, BankImportRow> otherSides = otherSidesInReview(i, rowList, booked.keySet());
        Set<Long> categoryIds =
                rowList.stream().anyMatch(r -> !r.getSuggestionAlternatives().isEmpty())
                        ? ledger.findCategoryIds(i.getUserId())
                        : Set.of();
        return new BankImportResponse(
                i.getId(),
                i.getAccountId(),
                i.getFileName(),
                i.getUploadedAt(),
                i.getCommittedAt(),
                i.getStatus(),
                i.getMapping().name(),
                i.getMapping().preset(),
                i.getMapping().format(),
                i.getRowsRead(),
                i.getRowsSkipped(),
                counts(byStatus),
                jevClient.getIfAvailable() != null,
                i.getErrors().stream().filter(e -> !e.warns()).toList(),
                i.getErrors().stream().filter(RowError::warns).toList(),
                reconciliation(i, account),
                rowList.stream()
                        .map(r -> toResponse(r, booked.get(r.getId()), otherSides.get(r.getId()), categoryIds))
                        .toList());
    }

    /**
     * For an import in review: its pending/accepted rows not yet linked to a ledger transaction whose transfer is
     * already booked, with that transaction's id, by row id. This is the commit's check
     * ({@link #transfersAlreadyBooked}) worked out when the import is read, so a row whose other side was committed
     * after this file was uploaded is pointed out before the commit refuses it. A row already set as a transfer must
     * name the transaction's other account; transactions a row of this import is already linked to are left out.
     */
    private Map<Long, Long> bookedOtherSides(BankImport i, List<BankImportRow> rowList) {
        if (i.getStatus() != BankImportStatus.REVIEW) {
            return Map.of();
        }
        List<BankImportRow> candidates = rowList.stream()
                .filter(r -> (r.getStatus() == RowStatus.PENDING || r.getStatus() == RowStatus.ACCEPTED)
                        && r.getDuplicateOf() == null)
                .toList();
        Set<Long> linked = rowList.stream()
                .map(BankImportRow::getDuplicateOf)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, Long> result = new HashMap<>();
        bookedTransfers(
                        i.getUserId(),
                        i.getAccountId(),
                        candidates,
                        linked,
                        (row, t) -> row.getKind() != TransactionKind.TRANSFER
                                || row.getTransferAccountId() == null
                                || row.getTransferAccountId().equals(t.getOtherAccountId()))
                .forEach((row, t) -> result.put(row.getId(), t.getTransactionId()));
        return result;
    }

    /**
     * For an import in review: its rows that are probably the other side of a transfer row (pending or accepted) of
     * another import in review into this account, by row id. Same amount with the opposite sign, at most 3 days apart,
     * one to one; a row already set as a transfer must name that import's account. Rows in {@code booked} already have
     * their other side in the ledger and are left out.
     */
    private Map<Long, BankImportRow> otherSidesInReview(BankImport i, List<BankImportRow> rowList, Set<Long> booked) {
        if (i.getStatus() != BankImportStatus.REVIEW) {
            return Map.of();
        }
        List<BankImportRow> open = rows.findOpenTransfersInto(i.getUserId(), i.getId(), i.getAccountId());
        if (open.isEmpty()) {
            return Map.of();
        }
        List<BankImportRow> mine = rowList.stream()
                .filter(r -> (r.getStatus() == RowStatus.PENDING || r.getStatus() == RowStatus.ACCEPTED)
                        && !booked.contains(r.getId()))
                .toList();
        List<DuplicateFinder.Row> keys = new ArrayList<>();
        for (int n = 0; n < mine.size(); n++) {
            keys.add(new DuplicateFinder.Row(
                    n, mine.get(n).getBookedOn(), mine.get(n).getAmount()));
        }
        Map<Long, BankImportRow> result = new HashMap<>();
        DuplicateFinder.closest(
                        keys,
                        open,
                        BankImportRow::getBookedOn,
                        other -> other.getAmount().negate(),
                        BankImportRow::getId,
                        (key, other) -> {
                            BankImportRow row = mine.get(key.index());
                            return row.getKind() != TransactionKind.TRANSFER
                                    || row.getTransferAccountId() == null
                                    || row.getTransferAccountId()
                                            .equals(other.getBankImport().getAccountId());
                        })
                .forEach((index, other) -> result.put(mine.get(index).getId(), other));
        return result;
    }

    private Reconciliation reconciliation(BankImport i, Account account) {
        if (i.getStatementBalance() == null) {
            return null;
        }
        String currency = account.getCurrency();
        BigDecimal statement = Money.display(i.getStatementBalance(), currency);
        if (i.getStatus() != BankImportStatus.COMMITTED) {
            return new Reconciliation(statement, i.getStatementDate(), null, null);
        }
        BigDecimal maney = Money.display(postings.balanceAsOf(account.getId(), i.getStatementDate()), currency);
        return new Reconciliation(statement, i.getStatementDate(), maney, statement.subtract(maney));
    }

    private static ImportCounts counts(Map<RowStatus, Long> byStatus) {
        int pending = byStatus.getOrDefault(RowStatus.PENDING, 0L).intValue();
        int accepted = byStatus.getOrDefault(RowStatus.ACCEPTED, 0L).intValue();
        int skipped = byStatus.getOrDefault(RowStatus.SKIPPED, 0L).intValue();
        int duplicates = byStatus.getOrDefault(RowStatus.DUPLICATE, 0L).intValue();
        return new ImportCounts(pending + accepted + skipped + duplicates, pending, accepted, skipped, duplicates);
    }

    /**
     * {@code bookedOtherSide}: the ledger transfer the row's other side is already in, see {@link #bookedOtherSides}.
     * {@code categoryIds}: the user's categories, so Jev's alternatives leave out categories deleted since.
     */
    private static BankImportRowResponse toResponse(
            BankImportRow r, Long bookedOtherSide, BankImportRow otherSide, Set<Long> categoryIds) {
        List<SuggestionAlternative> alternatives = r.getSuggestionAlternatives().stream()
                .filter(a -> categoryIds.contains(a.categoryId()))
                .toList();
        Long duplicateOf = r.getDuplicateOf() != null ? r.getDuplicateOf() : bookedOtherSide;
        boolean flagged = duplicateOf != null || otherSide != null;
        return new BankImportRowResponse(
                r.getId(),
                r.getRowNumber(),
                r.getBookedOn(),
                Money.display(r.getAmount(), r.getCurrency()),
                r.getCurrency(),
                r.getDescription(),
                r.getCounterparty(),
                r.getExternalId(),
                r.getMerchantCategory(),
                r.getStatus(),
                r.getKind(),
                r.getCategoryId(),
                r.getTransferAccountId(),
                r.getNote(),
                List.copyOf(r.getTags()),
                r.getSuggestionSource(),
                r.getSuggestedRuleId(),
                r.getSuggestionProbability(),
                r.getSuggestionFit(),
                alternatives,
                r.isSuggestionUnsure(),
                r.isUserDecided(),
                duplicateOf,
                otherSide == null ? null : otherSide.getBankImport().getId(),
                otherSide == null ? null : otherSide.getId(),
                flagged && r.getStatus() != RowStatus.DUPLICATE,
                r.getTransactionId(),
                Merchant.key(r.getDescription(), r.getCounterparty()));
    }

    /** A 400 about one row: "Row n: problem", with {@code rowNumber} n. */
    private static BadRequestException rowProblem(ErrorCode code, BankImportRow row, String problem) {
        return new BadRequestException(
                code, "Row " + row.getRowNumber() + ": " + problem, Map.of("rowNumber", row.getRowNumber()));
    }

    /** All the rows' numbers, for the problem's {@code rowNumbers} (the detail lists at most 30). */
    private static List<Integer> rowNumberList(List<BankImportRow> list) {
        return list.stream().map(BankImportRow::getRowNumber).toList();
    }

    private static String rowNumbers(List<BankImportRow> list) {
        String shown = list.stream()
                .limit(MAX_LISTED_ROWS)
                .map(r -> String.valueOf(r.getRowNumber()))
                .collect(Collectors.joining(", "));
        return (list.size() == 1 ? "row " : "rows ") + shown + (list.size() > MAX_LISTED_ROWS ? ", ..." : "");
    }

    private static List<String> cleanTags(List<String> tags) {
        if (tags == null) {
            return new ArrayList<>();
        }
        Set<String> seen = new HashSet<>();
        Set<String> result = new LinkedHashSet<>();
        for (String tag : tags) {
            String name = tag.trim();
            if (!name.isEmpty() && seen.add(name.toLowerCase(Locale.ROOT))) {
                result.add(name);
            }
        }
        return new ArrayList<>(result);
    }

    private static String truncate(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
