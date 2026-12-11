package com.giuseppesica.maney.planning.service;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.ledger.service.CategoryService;
import com.giuseppesica.maney.ledger.service.TagService;
import com.giuseppesica.maney.ledger.service.TransactionDraft;
import com.giuseppesica.maney.ledger.service.TransactionService;
import com.giuseppesica.maney.planning.dto.ConfirmRequest;
import com.giuseppesica.maney.planning.dto.DueResponse;
import com.giuseppesica.maney.planning.dto.DueResponse.AutoPosted;
import com.giuseppesica.maney.planning.dto.DueResponse.DueItem;
import com.giuseppesica.maney.planning.dto.OccurrenceResponse;
import com.giuseppesica.maney.planning.dto.RecurringTemplateRequest;
import com.giuseppesica.maney.planning.dto.RecurringTemplateResponse;
import com.giuseppesica.maney.planning.model.OccurrenceStatus;
import com.giuseppesica.maney.planning.model.RecurringOccurrence;
import com.giuseppesica.maney.planning.model.RecurringOccurrenceRepository;
import com.giuseppesica.maney.planning.model.RecurringTemplate;
import com.giuseppesica.maney.planning.model.RecurringTemplateRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recurring templates and their occurrences (docs/phase-6-planning.md). An occurrence is due when its date is on or
 * before today and it has no {@link RecurringOccurrence} row. Confirming creates the transaction through
 * {@link TransactionService} with {@code import_key = "recurring|<templateId>|<due date>"}.
 *
 * <p>Every call that handles occurrences (due, confirm, skip) and every template change takes the user's advisory
 * lock first, so two simultaneous calls cannot post the same occurrence twice; the unique (template, date) row and
 * the unique import key back it up.
 */
@Service
@Transactional
public class RecurringService {

    static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    /** At most this many occurrences per template in one due call (a weekly template left alone for ~10 years). */
    static final int MAX_DUE_PER_TEMPLATE = 500;

    private static final Comparator<RecurringTemplate> BY_NEXT_DUE = Comparator.comparing(
                    RecurringTemplate::getNextDueOn, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(t -> t.getName().toLowerCase())
            .thenComparing(RecurringTemplate::getId);

    private final RecurringTemplateRepository templates;
    private final RecurringOccurrenceRepository occurrences;
    private final AccountRepository accounts;
    private final CategoryService categoryService;
    private final TagService tagService;
    private final TransactionService transactionService;
    private final PlanningLock planningLock;
    private final Clock clock;

    public RecurringService(
            RecurringTemplateRepository templates,
            RecurringOccurrenceRepository occurrences,
            AccountRepository accounts,
            CategoryService categoryService,
            TagService tagService,
            TransactionService transactionService,
            PlanningLock planningLock,
            Clock clock) {
        this.templates = templates;
        this.occurrences = occurrences;
        this.accounts = accounts;
        this.categoryService = categoryService;
        this.tagService = tagService;
        this.transactionService = transactionService;
        this.planningLock = planningLock;
        this.clock = clock;
    }

    /** Next due first; finished templates last. */
    @Transactional(readOnly = true)
    public List<RecurringTemplateResponse> list(Long userId) {
        return templates.findByUserId(userId).stream()
                .sorted(BY_NEXT_DUE)
                .map(RecurringService::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public RecurringTemplateResponse get(Long userId, Long id) {
        return toResponse(findOwned(userId, id));
    }

    public RecurringTemplateResponse create(Long userId, RecurringTemplateRequest request) {
        lock(userId);
        RecurringTemplate template = new RecurringTemplate(userId);
        apply(userId, template, request);
        template.setAutoPost(Boolean.TRUE.equals(request.autoPost()));
        template.setActive(request.active() == null || request.active());
        template.setPausedOn(template.isActive() ? null : today());
        template.setNextDueOn(
                template.toSchedule().firstOnOrAfter(template.getStartOn()).orElse(null));
        return toResponse(templates.save(template));
    }

    /**
     * Schedule changes apply from the next unhandled occurrence on: occurrences already handled stay as they are, and
     * a due occurrence that is not on the new schedule is no longer proposed. Reactivating a paused template drops the
     * occurrences that fell while it was paused (after the pause day, before today) by recording them as
     * {@link OccurrenceStatus#PAUSED}; those already due when it was paused stay due.
     */
    public RecurringTemplateResponse update(Long userId, Long id, RecurringTemplateRequest request) {
        lock(userId);
        RecurringTemplate template = findOwned(userId, id);
        LocalDate previousNext = template.getNextDueOn();
        boolean wasActive = template.isActive();
        apply(userId, template, request);
        if (request.autoPost() != null) {
            template.setAutoPost(request.autoPost());
        }
        if (request.active() != null) {
            template.setActive(request.active());
        }

        LocalDate from = later(
                previousNext != null
                        ? previousNext
                        : occurrences.findLastDueOn(id).map(d -> d.plusDays(1)).orElse(template.getStartOn()),
                template.getStartOn());
        if (wasActive && !template.isActive()) {
            template.setPausedOn(today());
        } else if (!wasActive && template.isActive()) {
            dropPausedOccurrences(template, from);
            template.setPausedOn(null);
        }
        template.setNextDueOn(firstUnhandled(template, from));
        return toResponse(template);
    }

    /** Records as PAUSED the unhandled occurrences from {@code from} that fell after the pause day and before today. */
    private void dropPausedOccurrences(RecurringTemplate template, LocalDate from) {
        if (template.getPausedOn() == null) {
            return;
        }
        LocalDate today = today();
        LocalDate start = later(from, template.getPausedOn().plusDays(1));
        Set<LocalDate> done =
                occurrences.findByTemplateIdInAndDueOnGreaterThanEqual(List.of(template.getId()), start).stream()
                        .map(RecurringOccurrence::getDueOn)
                        .collect(Collectors.toSet());
        Schedule schedule = template.toSchedule();
        for (Optional<LocalDate> next = schedule.firstOnOrAfter(start);
                next.isPresent() && next.get().isBefore(today);
                next = schedule.after(next.get())) {
            if (!done.contains(next.get())) {
                occurrences.save(new RecurringOccurrence(template.getId(), next.get(), OccurrenceStatus.PAUSED, null));
            }
        }
    }

    /** The transactions it created stay; its occurrence rows go with it. */
    public void delete(Long userId, Long id) {
        lock(userId);
        templates.delete(findOwned(userId, id));
    }

    /**
     * Posts the due occurrences of auto-post templates, then lists the occurrences still waiting, oldest first. Called
     * by the dashboard on open, so auto-posting happens on demand like the price refresh.
     */
    public DueResponse due(Long userId) {
        lock(userId);
        LocalDate today = today();
        List<RecurringTemplate> dueTemplates = templates.findDue(userId, today);
        Map<Long, Set<LocalDate>> handled = handledFrom(dueTemplates);

        List<AutoPosted> autoPosted = new ArrayList<>();
        List<DueItem> due = new ArrayList<>();
        for (RecurringTemplate template : dueTemplates) {
            Schedule schedule = template.toSchedule();
            Set<LocalDate> done = handled.computeIfAbsent(template.getId(), id -> new HashSet<>());
            int listed = 0;
            for (Optional<LocalDate> next = Optional.of(template.getNextDueOn());
                    next.isPresent() && !next.get().isAfter(today) && listed < MAX_DUE_PER_TEMPLATE;
                    next = schedule.after(next.get())) {
                LocalDate dueOn = next.get();
                if (done.contains(dueOn)) {
                    continue;
                }
                listed++;
                String problem = null;
                if (template.isAutoPost()) {
                    TransactionDraft draft =
                            draft(template, template.getAmount(), dueOn, template.getAccount(), null, dueOn);
                    Optional<String> invalid = TransactionService.problemWith(draft);
                    if (invalid.isEmpty()) {
                        LedgerTransaction transaction = transactionService.record(userId, draft);
                        occurrences.save(new RecurringOccurrence(
                                template.getId(), dueOn, OccurrenceStatus.AUTO_POSTED, transaction.getId()));
                        done.add(dueOn);
                        autoPosted.add(new AutoPosted(
                                template.getId(),
                                template.getName(),
                                dueOn,
                                transaction.getId(),
                                template.getKind(),
                                amount(template),
                                currency(template)));
                        continue;
                    }
                    problem = invalid.get();
                }
                due.add(dueItem(template, dueOn, problem));
            }
            template.setNextDueOn(skipHandled(schedule, template.getNextDueOn(), done));
        }
        due.sort(Comparator.comparing(DueItem::dueOn).thenComparing(DueItem::templateId));
        autoPosted.sort(Comparator.comparing(AutoPosted::dueOn).thenComparing(AutoPosted::templateId));
        return new DueResponse(today, autoPosted, due);
    }

    /**
     * Creates the occurrence's transaction. Confirming an occurrence already confirmed or auto-posted returns it
     * unchanged; one already skipped is a 409.
     */
    public OccurrenceResponse confirm(Long userId, Long templateId, LocalDate dueOn, ConfirmRequest request) {
        lock(userId);
        RecurringTemplate template = findOwned(userId, templateId);
        Optional<RecurringOccurrence> existing = occurrences.findByTemplateIdAndDueOn(templateId, dueOn);
        if (existing.isPresent()) {
            switch (existing.get().getStatus()) {
                case SKIPPED ->
                    throw new ConflictException(ErrorCode.OCCURRENCE_SKIPPED, "This occurrence was skipped");
                case PAUSED ->
                    throw new ConflictException(
                            ErrorCode.OCCURRENCE_PAUSED, "This occurrence fell while the template was paused");
                default -> {}
            }
            return toResponse(existing.get(), template);
        }
        requireOpen(template, dueOn);
        ConfirmRequest overrides = request == null ? new ConfirmRequest(null, null, null, null) : request;
        Account account =
                overrides.accountId() == null ? template.getAccount() : account(userId, overrides.accountId());
        TransactionDraft draft = draft(
                template,
                overrides.amount() == null ? template.getAmount() : overrides.amount(),
                overrides.date() == null ? dueOn : overrides.date(),
                account,
                overrides.note(),
                dueOn);
        LedgerTransaction transaction = transactionService.record(userId, draft);
        RecurringOccurrence occurrence = occurrences.save(
                new RecurringOccurrence(templateId, dueOn, OccurrenceStatus.CONFIRMED, transaction.getId()));
        template.setNextDueOn(firstUnhandled(template, template.getNextDueOn()));
        return toResponse(occurrence, template);
    }

    /**
     * Marks the occurrence handled without a transaction. Skipping an occurrence already skipped (or dropped by a pause)
     * returns it unchanged; one already recorded is a 409.
     */
    public OccurrenceResponse skip(Long userId, Long templateId, LocalDate dueOn) {
        lock(userId);
        RecurringTemplate template = findOwned(userId, templateId);
        Optional<RecurringOccurrence> existing = occurrences.findByTemplateIdAndDueOn(templateId, dueOn);
        if (existing.isPresent()) {
            OccurrenceStatus status = existing.get().getStatus();
            if (status != OccurrenceStatus.SKIPPED && status != OccurrenceStatus.PAUSED) {
                throw new ConflictException(
                        ErrorCode.OCCURRENCE_RECORDED,
                        "This occurrence was already recorded: delete its transaction instead");
            }
            return toResponse(existing.get(), template);
        }
        requireOpen(template, dueOn);
        RecurringOccurrence occurrence =
                occurrences.save(new RecurringOccurrence(templateId, dueOn, OccurrenceStatus.SKIPPED, null));
        template.setNextDueOn(firstUnhandled(template, template.getNextDueOn()));
        return toResponse(occurrence, template);
    }

    /** 404 unless the template falls on {@code dueOn}; 409 if paused or the occurrence is before its next due date. */
    private static void requireOpen(RecurringTemplate template, LocalDate dueOn) {
        if (!template.toSchedule().fallsOn(dueOn)) {
            throw new NotFoundException("The template has no occurrence on " + dueOn);
        }
        if (!template.isActive()) {
            throw new ConflictException(ErrorCode.RECURRING_PAUSED, "The template is paused");
        }
        if (template.getNextDueOn() == null || dueOn.isBefore(template.getNextDueOn())) {
            throw new ConflictException(ErrorCode.OCCURRENCE_NOT_DUE, "This occurrence is no longer due");
        }
    }

    private void apply(Long userId, RecurringTemplate t, RecurringTemplateRequest r) {
        if (!r.kind().canBeCounted() && r.kind() != TransactionKind.TRANSFER) {
            throw new BadRequestException(
                    ErrorCode.RECURRING_KIND, "A recurring movement is an expense, an income or a transfer");
        }
        if (r.kind() != TransactionKind.TRANSFER && r.toAccountId() != null) {
            throw new BadRequestException(
                    ErrorCode.RECURRING_TO_ACCOUNT, "Only transfers have a destination account (toAccountId)");
        }
        if (r.endOn() != null && r.endOn().isBefore(r.startOn())) {
            throw new BadRequestException(ErrorCode.RECURRING_END_BEFORE_START, "endOn must not be before startOn");
        }
        t.setName(r.name().trim());
        t.setKind(r.kind());
        t.setAmount(r.amount());
        t.setAccount(account(userId, r.accountId()));
        t.setToAccount(r.toAccountId() == null ? null : account(userId, r.toAccountId()));
        t.setCategory(r.categoryId() == null ? null : categoryService.findOwned(userId, r.categoryId()));
        t.setNote(blankToNull(r.note()));
        Set<Tag> tags = tagService.resolve(userId, r.tags());
        t.getTags().clear();
        t.getTags().addAll(tags);
        applySchedule(t, r);
        t.setStartOn(r.startOn());
        t.setEndOn(r.endOn());
        TransactionService.problemWith(draft(t, t.getAmount(), t.getStartOn(), t.getAccount(), null, null))
                .ifPresent(problem -> {
                    throw new BadRequestException(problem);
                });
    }

    /** Stores the fields the schedule type uses and clears the others. */
    private static void applySchedule(RecurringTemplate t, RecurringTemplateRequest r) {
        t.setSchedule(r.schedule());
        t.setDayOfMonth(null);
        t.setDayOfWeek(null);
        t.setMonthOfYear(null);
        t.setIntervalMonths(null);
        switch (r.schedule()) {
            case MONTHLY -> t.setDayOfMonth(require(r.dayOfMonth(), "dayOfMonth"));
            case WEEKLY -> t.setDayOfWeek(require(r.dayOfWeek(), "dayOfWeek").getValue());
            case YEARLY -> {
                int month = require(r.month(), "month");
                int day = require(r.dayOfMonth(), "dayOfMonth");
                if (day > Month.of(month).maxLength()) {
                    throw new BadRequestException(
                            ErrorCode.SCHEDULE_INVALID_DAY, "Month " + month + " has no day " + day);
                }
                t.setMonthOfYear(month);
                t.setDayOfMonth(day);
            }
            case EVERY_N_MONTHS -> {
                t.setIntervalMonths(require(r.intervalMonths(), "intervalMonths"));
                t.setDayOfMonth(require(r.dayOfMonth(), "dayOfMonth"));
            }
        }
    }

    private static <T> T require(T value, String field) {
        if (value == null) {
            throw new BadRequestException(ErrorCode.SCHEDULE_INCOMPLETE, "This schedule needs " + field);
        }
        return value;
    }

    /**
     * The transaction of the occurrence due on {@code dueOn} (null: only to validate the template); {@code account}
     * replaces the template's {@code account}.
     */
    private static TransactionDraft draft(
            RecurringTemplate t, BigDecimal amount, LocalDate date, Account account, String note, LocalDate dueOn) {
        Account from = t.getKind() == TransactionKind.INCOME ? null : account;
        Account to = switch (t.getKind()) {
            case INCOME -> account;
            case TRANSFER -> t.getToAccount();
            default -> null;
        };
        return new TransactionDraft(
                date,
                t.getKind(),
                amount,
                from,
                to,
                t.getCategory(),
                note == null ? t.getNote() : note,
                null,
                new HashSet<>(t.getTags()),
                dueOn == null ? null : importKey(t.getId(), dueOn));
    }

    /** Fits {@code ledger_transaction.import_key} (64 characters) as is: at most 40 characters. */
    static String importKey(Long templateId, LocalDate dueOn) {
        return LedgerTransaction.RECURRING_KEY_PREFIX + templateId + "|" + dueOn;
    }

    /** The first occurrence on or after {@code from} without an occurrence row; null when none is left. */
    private LocalDate firstUnhandled(RecurringTemplate template, LocalDate from) {
        if (from == null) {
            return null;
        }
        Set<LocalDate> done = template.getId() == null
                ? Set.of()
                : occurrences.findByTemplateIdInAndDueOnGreaterThanEqual(List.of(template.getId()), from).stream()
                        .map(RecurringOccurrence::getDueOn)
                        .collect(Collectors.toSet());
        Schedule schedule = template.toSchedule();
        return skipHandled(schedule, schedule.firstOnOrAfter(from).orElse(null), done);
    }

    private static LocalDate skipHandled(Schedule schedule, LocalDate from, Set<LocalDate> done) {
        LocalDate next = from;
        while (next != null && done.contains(next)) {
            next = schedule.after(next).orElse(null);
        }
        return next;
    }

    private Map<Long, Set<LocalDate>> handledFrom(List<RecurringTemplate> dueTemplates) {
        if (dueTemplates.isEmpty()) {
            return new HashMap<>();
        }
        LocalDate oldest = dueTemplates.stream()
                .map(RecurringTemplate::getNextDueOn)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        List<Long> ids = dueTemplates.stream().map(RecurringTemplate::getId).toList();
        Map<Long, Set<LocalDate>> handled = new HashMap<>();
        occurrences
                .findByTemplateIdInAndDueOnGreaterThanEqual(ids, oldest)
                .forEach(o -> handled.computeIfAbsent(o.getTemplateId(), id -> new HashSet<>())
                        .add(o.getDueOn()));
        return handled;
    }

    private void lock(Long userId) {
        planningLock.lock(userId);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(USER_ZONE));
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private Account account(Long userId, Long id) {
        return accounts.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    private RecurringTemplate findOwned(Long userId, Long id) {
        return templates
                .findByUserIdAndId(userId, id)
                .orElseThrow(() -> new NotFoundException("Recurring template not found"));
    }

    private static String currency(RecurringTemplate t) {
        return t.getAccount().getCurrency();
    }

    private static BigDecimal amount(RecurringTemplate t) {
        return Money.display(t.getAmount(), currency(t));
    }

    private static List<String> tagNames(RecurringTemplate t) {
        return t.getTags().stream()
                .map(Tag::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private static DueItem dueItem(RecurringTemplate t, LocalDate dueOn, String problem) {
        return new DueItem(
                t.getId(),
                t.getName(),
                t.getKind(),
                dueOn,
                amount(t),
                currency(t),
                t.getAccount().getId(),
                t.getToAccount() == null ? null : t.getToAccount().getId(),
                t.getCategory() == null ? null : t.getCategory().getId(),
                t.getNote(),
                tagNames(t),
                t.isAutoPost(),
                problem);
    }

    private static OccurrenceResponse toResponse(RecurringOccurrence o, RecurringTemplate t) {
        return new OccurrenceResponse(t.getId(), o.getDueOn(), o.getStatus(), o.getTransactionId(), t.getNextDueOn());
    }

    private static RecurringTemplateResponse toResponse(RecurringTemplate t) {
        return new RecurringTemplateResponse(
                t.getId(),
                t.getName(),
                t.getKind(),
                amount(t),
                currency(t),
                t.getAccount().getId(),
                t.getToAccount() == null ? null : t.getToAccount().getId(),
                t.getCategory() == null ? null : t.getCategory().getId(),
                t.getNote(),
                tagNames(t),
                t.getSchedule(),
                t.getDayOfMonth(),
                t.getDayOfWeek() == null ? null : DayOfWeek.of(t.getDayOfWeek()),
                t.getMonthOfYear(),
                t.getIntervalMonths(),
                t.getStartOn(),
                t.getEndOn(),
                t.getNextDueOn(),
                t.isAutoPost(),
                t.isActive());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
