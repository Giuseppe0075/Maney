package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.investments.dto.TradeFilter;
import com.giuseppesica.maney.investments.dto.TradeRequest;
import com.giuseppesica.maney.investments.dto.TradeResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
import com.giuseppesica.maney.investments.service.PositionCalculator.Oversold;
import com.giuseppesica.maney.ledger.dto.PageResponse;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.Posting;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.ledger.service.TransactionDraft;
import com.giuseppesica.maney.ledger.service.TransactionService;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.service.PriceService;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Buys and sells. Each trade owns a ledger transaction (kind BUY/SELL, never counted) with one posting on the cash
 * account: a buy takes out amount + fees, a sell puts in amount − fees − taxes.
 */
@Service
@Transactional
public class TradeService {

    static final int MAX_PAGE_SIZE = 200;
    /** Where "today" is for the users (dates in the ledger are local dates). */
    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    private final TradeRepository trades;
    private final TransactionRepository transactions;
    private final TransactionService transactionService;
    private final AccountRepository accounts;
    private final PriceService priceService;
    private final Clock clock;
    private final Validator validator;

    public TradeService(
            TradeRepository trades,
            TransactionRepository transactions,
            TransactionService transactionService,
            AccountRepository accounts,
            PriceService priceService,
            Clock clock,
            Validator validator) {
        this.trades = trades;
        this.transactions = transactions;
        this.transactionService = transactionService;
        this.accounts = accounts;
        this.priceService = priceService;
        this.clock = clock;
        this.validator = validator;
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public PageResponse<TradeResponse> list(Long userId, TradeFilter filter, int page, int size) {
        PageRequest pageRequest = PageRequest.of(
                Math.max(page, 0),
                Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Order.desc("transaction.occurredOn"), Sort.Order.desc("id")));
        return PageResponse.of(
                trades.findAll(matching(userId, filter), pageRequest).map(TradeService::toResponse));
    }

    @Transactional(readOnly = true)
    public TradeResponse get(Long userId, Long id) {
        return toResponse(findOwned(userId, id));
    }

    public TradeResponse create(Long userId, TradeRequest request) {
        rejectFutureDate(request);
        lock(userId, List.of(request.instrumentId()));
        Account account = cashAccount(userId, request.accountId());
        Instrument instrument = priceService.instrument(userId, request.instrumentId());
        Trade trade = save(userId, request, account, instrument, null);
        requireCoveredSells(userId, instrument.getId(), BadRequestException::new);
        return toResponse(trade);
    }

    public TradeResponse update(Long userId, Long id, TradeRequest request) {
        Trade trade = findOwned(userId, id);
        rejectFutureDate(request);
        Long previousInstrumentId = trade.getInstrument().getId();
        lock(userId, List.of(previousInstrumentId, request.instrumentId()));
        Account account = cashAccount(userId, request.accountId());
        Instrument instrument = priceService.instrument(userId, request.instrumentId());
        transactionService.revise(trade.getTransaction(), draft(request, account, null));
        copy(request, instrument, trade);
        requireCoveredSells(userId, instrument.getId(), BadRequestException::new);
        if (!previousInstrumentId.equals(instrument.getId())) {
            requireCoveredSells(userId, previousInstrumentId, BadRequestException::new);
        }
        return toResponse(trade);
    }

    /** Deletes the trade and its ledger transaction; 409 if a later sell would no longer be covered. */
    public void delete(Long userId, Long id) {
        Trade trade = findOwned(userId, id);
        Long instrumentId = trade.getInstrument().getId();
        lock(userId, List.of(instrumentId));
        trades.delete(trade);
        transactions.delete(trade.getTransaction());
        requireCoveredSells(userId, instrumentId, ConflictException::new);
    }

    /**
     * Records imported trades in the caller's transaction, with the same rules as {@link #create} except the history
     * check: the importer checks each touched instrument once at the end with {@link #oversells} and rolls back if it
     * finds any. Returns the ledger transaction ids, in the order of {@code imported}.
     *
     * @throws BadRequestException if a trade is invalid (the message names its position, from 1)
     */
    public List<Long> importTrades(Long userId, List<ImportedTrade> imported) {
        for (int i = 0; i < imported.size(); i++) {
            TradeRequest request = imported.get(i).request();
            Set<ConstraintViolation<TradeRequest>> violations = validator.validate(request);
            if (!violations.isEmpty()) {
                ConstraintViolation<TradeRequest> v = violations.iterator().next();
                throw new BadRequestException("Trade %d: %s %s".formatted(i + 1, v.getPropertyPath(), v.getMessage()));
            }
            rejectFutureDate(request);
        }
        lock(userId, imported.stream().map(t -> t.request().instrumentId()).toList());
        Map<Long, Account> accountsById = new HashMap<>();
        Map<Long, Instrument> instrumentsById = new HashMap<>();
        List<Long> transactionIds = new ArrayList<>(imported.size());
        for (ImportedTrade t : imported) {
            TradeRequest request = t.request();
            Account account = request.accountId() == null
                    ? null
                    : accountsById.computeIfAbsent(request.accountId(), id -> cashAccount(userId, id));
            Instrument instrument =
                    instrumentsById.computeIfAbsent(request.instrumentId(), id -> priceService.instrument(userId, id));
            Trade trade = save(userId, request, account, instrument, t.importKey());
            transactionIds.add(trade.getTransaction().getId());
        }
        trades.flush();
        return transactionIds;
    }

    /**
     * Every sell of the user, in the given instruments, that exceeds the quantity held at its point of the history
     * (date, then id). Never throws: for the importer, which turns them into row errors.
     */
    public List<Oversell> oversells(Long userId, Collection<Long> instrumentIds) {
        trades.flush();
        List<Oversell> oversells = new ArrayList<>();
        for (Long instrumentId : instrumentIds.stream().distinct().sorted().toList()) {
            List<Trade> history = trades.findHistory(userId, instrumentId);
            List<Movement> movements =
                    history.stream().map(TradeService::movement).toList();
            for (Oversold oversold : PositionCalculator.oversells(movements)) {
                Trade sell = history.get(oversold.index());
                oversells.add(new Oversell(
                        sell.getTransaction().getId(),
                        sell.getTransaction().getOccurredOn(),
                        Rounding.quantity(sell.getQuantity()),
                        Rounding.quantity(oversold.held())));
            }
        }
        return oversells;
    }

    /** Fails if a sell of the instrument exceeds what is held at that point; the change must already be applied. */
    private void requireCoveredSells(
            Long userId, Long instrumentId, BiFunction<ErrorCode, String, ? extends RuntimeException> failure) {
        oversells(userId, List.of(instrumentId)).stream().findFirst().ifPresent(o -> {
            throw failure.apply(
                    ErrorCode.OVERSELL,
                    "The sell of %s on %s exceeds the %s held at that date"
                            .formatted(o.quantity(), o.date(), o.held()));
        });
    }

    /**
     * Serializes the trade changes of a user on the same instruments until the transaction ends, so two concurrent
     * changes cannot both pass the history check. Uses Postgres' two-int {@code pg_advisory_xact_lock(user, instrument)}
     * with the ids truncated to int: ids beyond 2^31 may share a lock with another pair, which only serializes more.
     * Locks are taken in ascending instrument order, so changes on two instruments cannot deadlock.
     */
    private void lock(Long userId, Collection<Long> instrumentIds) {
        instrumentIds.stream()
                .distinct()
                .sorted()
                .forEach(instrumentId -> trades.lockInstrument(userId.intValue(), instrumentId.intValue()));
    }

    private Trade save(Long userId, TradeRequest request, Account account, Instrument instrument, String importKey) {
        LedgerTransaction transaction = transactionService.record(userId, draft(request, account, importKey));
        Trade trade = new Trade(transaction);
        copy(request, instrument, trade);
        return trades.save(trade);
    }

    private void rejectFutureDate(TradeRequest request) {
        if (request.date().isAfter(LocalDate.now(clock.withZone(USER_ZONE)))) {
            throw new BadRequestException(ErrorCode.FUTURE_TRADE, "A trade cannot be in the future");
        }
    }

    static Movement movement(Trade t) {
        return new Movement(t.getSide(), t.getQuantity(), t.getAmount(), t.getFees(), t.getTaxes());
    }

    private static TransactionDraft draft(TradeRequest r, Account account, String importKey) {
        BigDecimal fees = orZero(r.fees());
        BigDecimal taxes = orZero(r.taxes());
        if (r.side() == TradeSide.BUY && taxes.signum() != 0) {
            throw new BadRequestException(ErrorCode.TAXES_ON_BUY, "Taxes are only withheld on sells");
        }
        BigDecimal cash = cash(r.side(), r.amount(), fees, taxes);
        if (cash.signum() <= 0) {
            throw new BadRequestException(
                    ErrorCode.COSTS_EXCEED_AMOUNT, "Fees and taxes exceed the amount of the sell");
        }
        boolean buy = r.side() == TradeSide.BUY;
        return new TransactionDraft(
                r.date(),
                r.side().transactionKind(),
                cash,
                buy ? account : null,
                buy ? null : account,
                null,
                r.note(),
                false,
                Set.of(),
                importKey);
    }

    /** What a buy costs (amount + fees) or a sell yields (amount - fees - taxes). */
    private static BigDecimal cash(TradeSide side, BigDecimal amount, BigDecimal fees, BigDecimal taxes) {
        return side == TradeSide.BUY ? amount.add(fees) : amount.subtract(fees).subtract(taxes);
    }

    private static void copy(TradeRequest r, Instrument instrument, Trade trade) {
        trade.set(instrument, r.side(), r.quantity(), r.amount(), orZero(r.fees()), orZero(r.taxes()));
    }

    /** Null when the trade moves no money. */
    private Account cashAccount(Long userId, Long accountId) {
        if (accountId == null) {
            return null;
        }
        Account account = accounts.findByUserIdAndId(userId, accountId)
                .orElseThrow(() -> new NotFoundException("Account not found"));
        if (!PriceService.BASE_CURRENCY.equals(account.getCurrency())) {
            throw new BadRequestException(ErrorCode.TRADE_CURRENCY, "Trades can only use EUR accounts for now");
        }
        return account;
    }

    private Trade findOwned(Long userId, Long id) {
        return trades.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Trade not found"));
    }

    private static Specification<Trade> matching(Long userId, TradeFilter f) {
        return (root, query, cb) -> {
            Join<Trade, LedgerTransaction> transaction = root.join("transaction");
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(transaction.get("userId"), userId));
            if (f != null && f.instrumentId() != null) {
                where.add(cb.equal(root.get("instrument").get("id"), f.instrumentId()));
            }
            if (f != null && f.from() != null) {
                where.add(cb.greaterThanOrEqualTo(transaction.get("occurredOn"), f.from()));
            }
            if (f != null && f.to() != null) {
                where.add(cb.lessThanOrEqualTo(transaction.get("occurredOn"), f.to()));
            }
            if (f != null && f.accountId() != null) {
                Subquery<Long> sub = query.subquery(Long.class);
                Root<Posting> posting = sub.from(Posting.class);
                sub.select(posting.get("id"))
                        .where(
                                cb.equal(posting.get("transaction"), transaction),
                                cb.equal(posting.get("account").get("id"), f.accountId()));
                where.add(cb.exists(sub));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }

    static TradeResponse toResponse(Trade t) {
        LedgerTransaction transaction = t.getTransaction();
        Account account = transaction.getPostings().isEmpty()
                ? null
                : transaction.getPostings().getFirst().getAccount();
        return new TradeResponse(
                t.getId(),
                transaction.getId(),
                transaction.getOccurredOn(),
                t.getSide(),
                t.getInstrument().getId(),
                account == null ? null : account.getId(),
                Rounding.quantity(t.getQuantity()),
                Rounding.tradeAmount(t.getAmount()),
                Rounding.tradeAmount(t.getFees()),
                Rounding.tradeAmount(t.getTaxes()),
                Rounding.price(t.getAmount().divide(t.getQuantity(), Rounding.PRECISION)),
                Rounding.tradeAmount(cash(t.getSide(), t.getAmount(), t.getFees(), t.getTaxes())),
                transaction.getNote());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return Objects.requireNonNullElse(value, ZERO);
    }
}
