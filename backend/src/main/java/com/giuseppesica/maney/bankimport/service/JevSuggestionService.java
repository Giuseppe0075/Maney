package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.SuggestResponse;
import com.giuseppesica.maney.bankimport.model.BankImport;
import com.giuseppesica.maney.bankimport.model.BankImportRepository;
import com.giuseppesica.maney.bankimport.model.BankImportRow;
import com.giuseppesica.maney.bankimport.model.BankImportRowRepository;
import com.giuseppesica.maney.bankimport.model.BankImportStatus;
import com.giuseppesica.maney.bankimport.model.LedgerLookupRepository;
import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.bankimport.model.SuggestionAlternative;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.bankimport.service.JevQuestions.CategoryInfo;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Options;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Outcome;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.CategoryRepository;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Category suggestions from Jev for an import in review (docs/jev-suggestions.md). Three steps, so no transaction is
 * open while Jev answers: the context (rows, categories, hints, examples) is read in one read-only transaction; Jev is
 * asked once per row, up to {@code maney.jev.concurrency} requests at a time, outside any transaction; the answers are
 * written in one transaction, each only to a row the user has not changed meanwhile.
 */
@Service
public class JevSuggestionService {

    /** Rows asked per call; the rest stay as they are and the frontend can call again. */
    static final int MAX_ROWS = 300;

    private static final Logger log = LoggerFactory.getLogger(JevSuggestionService.class);
    private static final List<TransactionKind> KINDS = List.of(TransactionKind.EXPENSE, TransactionKind.INCOME);

    private final BankImportRepository imports;
    private final BankImportRowRepository rows;
    private final LedgerLookupRepository ledger;
    private final CategoryRepository categories;
    private final BankImportService importService;
    private final ObjectProvider<JevClient> jevClient;
    private final ManeyProperties.Jev settings;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate readWrite;
    /** Imports with a call under way (one instance of the app, so memory is enough). */
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public JevSuggestionService(
            BankImportRepository imports,
            BankImportRowRepository rows,
            LedgerLookupRepository ledger,
            CategoryRepository categories,
            BankImportService importService,
            ObjectProvider<JevClient> jevClient,
            ManeyProperties properties,
            PlatformTransactionManager transactionManager) {
        this.imports = imports;
        this.rows = rows;
        this.ledger = ledger;
        this.categories = categories;
        this.importService = importService;
        this.jevClient = jevClient;
        this.settings = properties.jev();
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.readWrite = new TransactionTemplate(transactionManager);
    }

    /** What a row looked like when it was read: it is written only if it still looks the same. */
    private record Snapshot(
            Long id, TransactionKind kind, SuggestionSource source, Long categoryId, JevQuestions.Row row) {}

    private record Context(List<Snapshot> rows, Map<TransactionKind, Options> options) {}

    /** {@code asked}: requests started (or skipped after a stop); {@code notAsked}: left out by the deadline. */
    private record Answers(Map<Long, Outcome> outcomes, int asked, int failed, int notAsked, String problem) {}

    /**
     * Asks Jev about the import's pending expense and income rows that no rule matched (at most {@value #MAX_ROWS}).
     *
     * @throws NotFoundException if the import is not the user's
     * @throws ConflictException {@code ASSISTANT_NOT_CONFIGURED} without a key, {@code IMPORT_NOT_OPEN} if the
     *     import is committed or discarded, {@code SUGGESTION_RUNNING} if a call for the same import is under way
     */
    public SuggestResponse suggest(Long userId, Long importId) {
        // Ownership, key and status first, so another user's import is a 404 whether or not it is running.
        Context context = Objects.requireNonNull(readOnly.execute(status -> context(userId, importId)));
        if (!running.add(importId)) {
            throw new ConflictException(
                    ErrorCode.SUGGESTION_RUNNING, "Jev is already suggesting categories for this import");
        }
        try {
            Answers answers = ask(context);
            int suggested =
                    Objects.requireNonNull(readWrite.execute(status -> write(userId, importId, context, answers)));
            return new SuggestResponse(
                    importService.get(userId, importId),
                    answers.asked(),
                    suggested,
                    answers.failed(),
                    answers.notAsked(),
                    answers.problem());
        } finally {
            running.remove(importId);
        }
    }

    // --- 1. Read ---

    private Context context(Long userId, Long importId) {
        BankImport bankImport = imports.findByUserIdAndId(userId, importId)
                .orElseThrow(() -> new NotFoundException("Import not found"));
        if (jevClient.getIfAvailable() == null) {
            throw new ConflictException(
                    ErrorCode.ASSISTANT_NOT_CONFIGURED,
                    "Jev is not set up on this server: set MANEY_JEV_API_KEY to get category suggestions");
        }
        requireInReview(bankImport);
        List<BankImportRow> eligible = rows.findByBankImportIdOrderByRowNumberAscIdAsc(importId).stream()
                .filter(r -> r.getStatus() == RowStatus.PENDING
                        && !r.isUserDecided()
                        && KINDS.contains(r.getKind())
                        && r.getSuggestionSource() != SuggestionSource.RULE)
                .toList();
        if (eligible.isEmpty()) {
            return new Context(List.of(), Map.of());
        }

        List<Category> owned = categories.findByUserId(userId);
        List<CategoryInfo> infos = owned.stream()
                .map(c -> new CategoryInfo(
                        c.getId(),
                        c.getName(),
                        c.getParent() == null ? null : c.getParent().getId(),
                        c.getHint()))
                .toList();
        List<JevQuestions.Usage> usage = ledger.countCategoryUses(userId, KINDS).stream()
                .map(u -> new JevQuestions.Usage(u.getCategoryId(), u.getKind(), u.getUses()))
                .toList();
        // Committed bank rows first, then notes of the ledger; each newest first.
        List<JevQuestions.Example> examples = new ArrayList<>();
        rows.findCategorizedRows(userId, KINDS)
                .forEach(r -> examples.add(new JevQuestions.Example(
                        r.getCategoryId(), r.getKind(), Merchant.text(r.getDescription(), r.getCounterparty()))));
        ledger.findCategorizedNotes(userId, KINDS)
                .forEach(n -> examples.add(new JevQuestions.Example(n.getCategoryId(), n.getKind(), n.getNote())));

        Map<TransactionKind, Options> options = new EnumMap<>(TransactionKind.class);
        for (TransactionKind kind : KINDS) {
            options.put(kind, JevQuestions.options(infos, usage, examples, kind));
        }
        List<Snapshot> snapshots = eligible.stream()
                .filter(r -> !options.get(r.getKind()).isEmpty())
                .limit(MAX_ROWS)
                .map(r -> new Snapshot(
                        r.getId(),
                        r.getKind(),
                        r.getSuggestionSource(),
                        r.getCategoryId(),
                        new JevQuestions.Row(
                                r.getDescription(),
                                r.getCounterparty(),
                                r.getAmount(),
                                r.getCurrency(),
                                r.getKind(),
                                r.getMerchantCategory())))
                .toList();
        return new Context(snapshots, options);
    }

    private static void requireInReview(BankImport bankImport) {
        if (bankImport.getStatus() != BankImportStatus.REVIEW) {
            throw new ConflictException(
                    ErrorCode.IMPORT_NOT_OPEN,
                    "The import is " + bankImport.getStatus().name().toLowerCase(Locale.ROOT)
                            + ": only an import in review can be changed",
                    Map.of("importStatus", bankImport.getStatus().name()));
        }
    }

    // --- 2. Ask (no transaction) ---

    /**
     * Up to {@code concurrency} requests at a time. A refused key or request stops the call (the rows not asked yet
     * count as failed). Past {@code maney.jev.deadline} no request is started: those rows count as not asked.
     */
    private Answers ask(Context context) {
        JevClient client = jevClient.getIfAvailable();
        if (context.rows().isEmpty() || client == null) {
            return new Answers(Map.of(), 0, 0, 0, null);
        }
        long deadline = System.nanoTime() + settings.deadline().toNanos();
        Semaphore permits = new Semaphore(settings.concurrency());
        AtomicReference<String> stopped = new AtomicReference<>();
        AtomicInteger started = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicInteger notAsked = new AtomicInteger();
        AtomicReference<String> lastProblem = new AtomicReference<>();
        Map<Long, Outcome> outcomes = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Snapshot snapshot : context.rows()) {
                Options options = context.options().get(snapshot.kind());
                executor.submit(() -> {
                    try {
                        long left = deadline - System.nanoTime();
                        if (left <= 0 || !permits.tryAcquire(left, TimeUnit.NANOSECONDS)) {
                            notAsked.incrementAndGet();
                            return;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        notAsked.incrementAndGet();
                        return;
                    }
                    try {
                        if (System.nanoTime() - deadline >= 0) {
                            notAsked.incrementAndGet();
                            return;
                        }
                        started.incrementAndGet();
                        if (stopped.get() != null) {
                            failed.incrementAndGet();
                            return;
                        }
                        JevRequest request = JevQuestions.request(settings.model(), snapshot.row(), options);
                        outcomes.put(snapshot.id(), JevQuestions.read(client.ask(request), options));
                    } catch (JevException e) {
                        failed.incrementAndGet();
                        lastProblem.set(e.getMessage());
                        if (e.kind().stopsTheCall()) {
                            stopped.compareAndSet(null, e.getMessage());
                        }
                        log.debug("Jev failed for bank row {}: {}", snapshot.id(), e.getMessage());
                    } catch (RuntimeException e) {
                        failed.incrementAndGet();
                        lastProblem.set("Jev could not be asked");
                        log.warn("Asking Jev about bank row {} failed", snapshot.id(), e);
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        String problem;
        if (stopped.get() != null) {
            problem = stopped.get();
        } else if (notAsked.get() > 0) {
            problem = "Jev ran out of time: ask again for the remaining " + notAsked.get() + " rows";
        } else if (started.get() > 0 && failed.get() == started.get()) {
            problem = lastProblem.get();
        } else {
            problem = null;
        }
        return new Answers(outcomes, started.get(), failed.get(), notAsked.get(), problem);
    }

    // --- 3. Write ---

    /** Returns how many rows got a category from Jev. */
    private int write(Long userId, Long importId, Context context, Answers answers) {
        if (answers.outcomes().isEmpty()) {
            return 0;
        }
        // Locked as review and commit do, so a review saved meanwhile is either fully before or fully after this.
        BankImport bankImport =
                imports.findForUpdate(userId, importId).orElseThrow(() -> new NotFoundException("Import not found"));
        requireInReview(bankImport);
        Map<Long, BankImportRow> current = new HashMap<>();
        rows.findByBankImportIdOrderByRowNumberAscIdAsc(importId).forEach(r -> current.put(r.getId(), r));
        // A category deleted while Jev was answering is not suggested.
        Set<Long> categoryIds = ledger.findCategoryIds(userId);
        int suggested = 0;
        for (Snapshot snapshot : context.rows()) {
            Outcome outcome = answers.outcomes().get(snapshot.id());
            BankImportRow row = current.get(snapshot.id());
            if (outcome == null || row == null || !unchanged(row, snapshot)) {
                continue;
            }
            if (outcome.categoryId() != null && !categoryIds.contains(outcome.categoryId())) {
                continue;
            }
            List<SuggestionAlternative> alternatives = outcome.alternatives().stream()
                    .filter(a -> categoryIds.contains(a.categoryId()))
                    .toList();
            row.setCategoryId(outcome.categoryId());
            row.setSuggestionSource(outcome.source());
            row.setSuggestedRuleId(null);
            row.setSuggestionProbability(outcome.probability());
            row.setSuggestionFit(outcome.fit());
            row.setSuggestionAlternatives(new ArrayList<>(alternatives));
            row.setSuggestionUnsure(outcome.unsure());
            if (outcome.source() == SuggestionSource.JEV) {
                suggested++;
            }
        }
        return suggested;
    }

    /**
     * Still pending, not decided by the user, with the kind, source and category it had when it was read: the user has
     * not touched it.
     */
    private static boolean unchanged(BankImportRow row, Snapshot snapshot) {
        return row.getStatus() == RowStatus.PENDING
                && !row.isUserDecided()
                && row.getKind() == snapshot.kind()
                && row.getSuggestionSource() == snapshot.source()
                && Objects.equals(row.getCategoryId(), snapshot.categoryId());
    }
}
