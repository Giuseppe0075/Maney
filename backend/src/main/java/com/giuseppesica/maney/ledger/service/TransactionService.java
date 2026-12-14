package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.dto.PageResponse;
import com.giuseppesica.maney.ledger.dto.TransactionFilter;
import com.giuseppesica.maney.ledger.dto.TransactionRequest;
import com.giuseppesica.maney.ledger.dto.TransactionResponse;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.Posting;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.ledger.model.TransactionRepository.TradeLink;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class TransactionService {

    static final int MAX_PAGE_SIZE = 200;

    private final TransactionRepository transactions;
    private final AccountRepository accounts;
    private final CategoryService categoryService;
    private final TagService tagService;

    public TransactionService(
            TransactionRepository transactions,
            AccountRepository accounts,
            CategoryService categoryService,
            TagService tagService) {
        this.transactions = transactions;
        this.accounts = accounts;
        this.categoryService = categoryService;
        this.tagService = tagService;
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public PageResponse<TransactionResponse> list(Long userId, TransactionFilter filter, int page, int size) {
        PageRequest pageRequest = PageRequest.of(
                Math.max(page, 0),
                Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Order.desc("occurredOn"), Sort.Order.desc("id")));
        Page<LedgerTransaction> found = transactions.findAll(matching(userId, filter), pageRequest);
        Map<Long, Long> tradeIds = tradeIds(userId, found.getContent());
        return PageResponse.of(found.map(t -> toResponse(t, tradeIds.get(t.getId()))));
    }

    @Transactional(readOnly = true)
    public TransactionResponse get(Long userId, Long id) {
        LedgerTransaction transaction = findOwned(userId, id);
        if (transaction.getPostings().isEmpty()) {
            throw new NotFoundException("Transaction not found"); // a trade that moves no money: not a movement
        }
        return toResponse(transaction, tradeIds(userId, List.of(transaction)).get(id));
    }

    public TransactionResponse create(Long userId, TransactionRequest request) {
        rejectTradeKind(request);
        return toResponse(record(userId, draftFrom(userId, request, null)), null);
    }

    public TransactionResponse update(Long userId, Long id, TransactionRequest request) {
        LedgerTransaction transaction = findOwned(userId, id);
        rejectTrade(transaction);
        rejectTradeKind(request);
        apply(transaction, draftFrom(userId, request, transaction.getImportKey()));
        return toResponse(transaction, null);
    }

    public void delete(Long userId, Long id) {
        LedgerTransaction transaction = findOwned(userId, id);
        rejectTrade(transaction);
        transactions.delete(transaction);
    }

    /**
     * Replaces the content of an existing transaction. For the investments package, which owns BUY/SELL transactions;
     * the caller must already have checked that {@code transaction} belongs to the user.
     */
    public void revise(LedgerTransaction transaction, TransactionDraft draft) {
        apply(transaction, draft);
    }

    private static void rejectTrade(LedgerTransaction transaction) {
        if (transaction.getKind().isTrade()) {
            throw new ConflictException(
                    ErrorCode.TRADE_TRANSACTION, "This transaction belongs to a trade: edit it from the trades");
        }
    }

    private static void rejectTradeKind(TransactionRequest request) {
        if (request.kind() != null && request.kind().isTrade()) {
            throw new BadRequestException(
                    ErrorCode.TRADE_KIND, "Buys and sells are recorded as trades, not as plain transactions");
        }
    }

    /** Validates and saves a transaction whose references belong to {@code userId}. */
    public LedgerTransaction record(Long userId, TransactionDraft draft) {
        LedgerTransaction transaction = new LedgerTransaction(userId);
        transaction.setImportKey(draft.importKey());
        apply(transaction, draft);
        return transactions.save(transaction);
    }

    /**
     * Checks that the accounts fit the kind and returns whether the transaction counts as income/expense.
     *
     * @throws BadRequestException if the draft is not a valid transaction
     */
    public static boolean check(TransactionDraft draft) {
        problemWith(draft).ifPresent(message -> {
            throw new BadRequestException(message);
        });
        return draft.kind().canBeCounted() && (draft.counted() == null || draft.counted());
    }

    /** Why the draft is not a valid transaction, or empty if it is. */
    public static Optional<String> problemWith(TransactionDraft d) {
        Account from = d.from();
        Account to = d.to();
        String problem = switch (d.kind()) {
            case EXPENSE ->
                from != null && to == null
                        ? null
                        : "An expense takes money out of one account: set only the source account";
            case INCOME ->
                to != null && from == null
                        ? null
                        : "An income puts money into one account: set only the destination account";
            case TRANSFER -> {
                if (from == null || to == null) {
                    yield "A transfer needs a source and a destination account";
                }
                if (sameAccount(from, to)) {
                    yield "Source and destination accounts must be different";
                }
                yield from.getCurrency().equals(to.getCurrency())
                        ? null
                        : "Transfers between accounts in different currencies are not supported yet";
            }
            case ADJUSTMENT -> (from == null) != (to == null) ? null : "An adjustment changes exactly one account";
            // A trade may move no money at all: its purchase was already booked as an expense.
            case BUY -> to == null ? null : "A buy takes cash out of at most one account";
            case SELL -> from == null ? null : "A sell puts cash into at most one account";
        };
        if (problem == null && !d.kind().canBeCounted() && Boolean.TRUE.equals(d.counted())) {
            problem = "Transfers, adjustments and trades never count as income or expense";
        }
        return Optional.ofNullable(problem);
    }

    private void apply(LedgerTransaction transaction, TransactionDraft draft) {
        boolean counted = check(draft);
        transaction.setOccurredOn(draft.date());
        transaction.setKind(draft.kind());
        transaction.setCategory(draft.category());
        transaction.setNote(blankToNull(draft.note()));
        transaction.setCounted(counted);
        transaction.setMoney(draft.amount(), draft.from(), draft.to());
        transaction.getTags().clear();
        if (draft.tags() != null) {
            transaction.getTags().addAll(draft.tags());
        }
    }

    private TransactionDraft draftFrom(Long userId, TransactionRequest r, String importKey) {
        Account from = r.fromAccountId() == null ? null : account(userId, r.fromAccountId());
        Account to = r.toAccountId() == null ? null : account(userId, r.toAccountId());
        Category category = r.categoryId() == null ? null : categoryService.findOwned(userId, r.categoryId());
        Set<Tag> tags = tagService.resolve(userId, r.tags());
        return new TransactionDraft(
                r.date(), r.kind(), r.amount(), from, to, category, r.note(), r.counted(), tags, importKey);
    }

    private Account account(Long userId, Long id) {
        return accounts.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    private LedgerTransaction findOwned(Long userId, Long id) {
        return transactions
                .findByUserIdAndId(userId, id)
                .orElseThrow(() -> new NotFoundException("Transaction not found"));
    }

    private static Specification<LedgerTransaction> matching(Long userId, TransactionFilter f) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(root.get("userId"), userId));
            // Trades that move no money have no postings: they are not movements.
            Subquery<Long> anyPosting = query.subquery(Long.class);
            Root<Posting> moved = anyPosting.from(Posting.class);
            anyPosting.select(moved.get("id")).where(cb.equal(moved.get("transaction"), root));
            where.add(cb.exists(anyPosting));
            if (f == null) {
                return cb.and(where.toArray(Predicate[]::new));
            }
            if (f.from() != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("occurredOn"), f.from()));
            }
            if (f.to() != null) {
                where.add(cb.lessThanOrEqualTo(root.get("occurredOn"), f.to()));
            }
            if (f.kind() != null) {
                where.add(cb.equal(root.get("kind"), f.kind()));
            }
            if (f.categoryId() != null) {
                Join<LedgerTransaction, Category> category = root.join("category", JoinType.LEFT);
                where.add(cb.or(
                        cb.equal(category.get("id"), f.categoryId()),
                        cb.equal(category.get("parent").get("id"), f.categoryId())));
            }
            if (f.accountId() != null) {
                Subquery<Long> sub = query.subquery(Long.class);
                Root<Posting> posting = sub.from(Posting.class);
                sub.select(posting.get("id"))
                        .where(
                                cb.equal(posting.get("transaction"), root),
                                cb.equal(posting.get("account").get("id"), f.accountId()));
                where.add(cb.exists(sub));
            }
            if (f.tag() != null && !f.tag().isBlank()) {
                Subquery<Long> sub = query.subquery(Long.class);
                Root<LedgerTransaction> tagged = sub.from(LedgerTransaction.class);
                Join<LedgerTransaction, Tag> tag = tagged.join("tags");
                sub.select(tagged.get("id"))
                        .where(
                                cb.equal(tagged, root),
                                cb.equal(
                                        cb.lower(tag.get("name")),
                                        f.tag().trim().toLowerCase(Locale.ROOT)));
                where.add(cb.exists(sub));
            }
            if (f.q() != null && !f.q().isBlank()) {
                where.add(cb.like(cb.lower(root.get("note")), "%" + f.q().trim().toLowerCase(Locale.ROOT) + "%"));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }

    /** Trade id by transaction id for the BUY/SELL ones among {@code page}: one query, none if there are none. */
    private Map<Long, Long> tradeIds(Long userId, List<LedgerTransaction> page) {
        List<Long> tradeTransactionIds = page.stream()
                .filter(t -> t.getKind().isTrade())
                .map(LedgerTransaction::getId)
                .toList();
        if (tradeTransactionIds.isEmpty()) {
            return Map.of();
        }
        return transactions.findTradeLinks(userId, tradeTransactionIds).stream()
                .collect(Collectors.toMap(TradeLink::getTransactionId, TradeLink::getTradeId));
    }

    static TransactionResponse toResponse(LedgerTransaction t, Long tradeId) {
        Posting any = t.getPostings().getFirst();
        return new TransactionResponse(
                t.getId(),
                t.getOccurredOn(),
                t.getKind(),
                Money.display(any.getAmount().abs(), any.getCurrency()),
                any.getCurrency(),
                t.outgoing().map(p -> p.getAccount().getId()).orElse(null),
                t.incoming().map(p -> p.getAccount().getId()).orElse(null),
                t.getCategory() == null ? null : t.getCategory().getId(),
                t.getNote(),
                t.isCounted(),
                t.getTags().stream()
                        .map(Tag::getName)
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .toList(),
                t.getImportKey() != null && !t.isRecurring(),
                t.isRecurring(),
                tradeId);
    }

    private static boolean sameAccount(Account a, Account b) {
        return a == b || (a.getId() != null && Objects.equals(a.getId(), b.getId()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
