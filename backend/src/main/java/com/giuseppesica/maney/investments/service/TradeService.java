package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.investments.dto.TradeFilter;
import com.giuseppesica.maney.investments.dto.TradeRequest;
import com.giuseppesica.maney.investments.dto.TradeResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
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

    public TradeService(
            TradeRepository trades,
            TransactionRepository transactions,
            TransactionService transactionService,
            AccountRepository accounts,
            PriceService priceService,
            Clock clock) {
        this.trades = trades;
        this.transactions = transactions;
        this.transactionService = transactionService;
        this.accounts = accounts;
        this.priceService = priceService;
        this.clock = clock;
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
        Account account = cashAccount(userId, request.accountId());
        Instrument instrument = priceService.instrument(request.instrumentId());
        LedgerTransaction transaction = transactionService.record(userId, draft(request, account));
        Trade trade = new Trade(transaction);
        copy(request, instrument, trade);
        trades.save(trade);
        requireCoveredSells(userId, instrument.getId(), BadRequestException::new);
        return toResponse(trade);
    }

    public TradeResponse update(Long userId, Long id, TradeRequest request) {
        Trade trade = findOwned(userId, id);
        rejectFutureDate(request);
        Long previousInstrumentId = trade.getInstrument().getId();
        Account account = cashAccount(userId, request.accountId());
        Instrument instrument = priceService.instrument(request.instrumentId());
        transactionService.revise(trade.getTransaction(), draft(request, account));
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
        trades.delete(trade);
        transactions.delete(trade.getTransaction());
        requireCoveredSells(userId, instrumentId, ConflictException::new);
    }

    /**
     * Walks the user's trades of the instrument (date, then id) and fails if a sell exceeds the quantity held at that
     * point. Runs after the change is flushed, so the history is the one that would be committed.
     */
    private void requireCoveredSells(
            Long userId, Long instrumentId, Function<String, ? extends RuntimeException> failure) {
        trades.flush();
        List<Trade> history = trades.findHistory(userId, instrumentId);
        List<Movement> movements = history.stream().map(TradeService::movement).toList();
        OptionalInt oversell = PositionCalculator.firstOversell(movements);
        if (oversell.isPresent()) {
            Trade sell = history.get(oversell.getAsInt());
            BigDecimal held = PositionCalculator.position(movements.subList(0, oversell.getAsInt()))
                    .quantity();
            throw failure.apply("The sell of %s on %s exceeds the %s held at that date"
                    .formatted(
                            Rounding.quantity(sell.getQuantity()),
                            sell.getTransaction().getOccurredOn(),
                            Rounding.quantity(held)));
        }
    }

    private void rejectFutureDate(TradeRequest request) {
        if (request.date().isAfter(LocalDate.now(clock.withZone(USER_ZONE)))) {
            throw new BadRequestException("A trade cannot be in the future");
        }
    }

    static Movement movement(Trade t) {
        return new Movement(t.getSide(), t.getQuantity(), t.getAmount(), t.getFees(), t.getTaxes());
    }

    private static TransactionDraft draft(TradeRequest r, Account account) {
        BigDecimal fees = orZero(r.fees());
        BigDecimal taxes = orZero(r.taxes());
        BigDecimal cash;
        if (r.side() == TradeSide.BUY) {
            if (taxes.signum() != 0) {
                throw new BadRequestException("Taxes are only withheld on sells");
            }
            cash = r.amount().add(fees);
        } else {
            cash = r.amount().subtract(fees).subtract(taxes);
            if (cash.signum() <= 0) {
                throw new BadRequestException("Fees and taxes exceed the amount of the sell");
            }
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
                null);
    }

    private static void copy(TradeRequest r, Instrument instrument, Trade trade) {
        trade.set(instrument, r.side(), r.quantity(), r.amount(), orZero(r.fees()), orZero(r.taxes()));
    }

    private Account cashAccount(Long userId, Long accountId) {
        Account account = accounts.findByUserIdAndId(userId, accountId)
                .orElseThrow(() -> new NotFoundException("Account not found"));
        if (!PriceService.BASE_CURRENCY.equals(account.getCurrency())) {
            throw new BadRequestException("Trades can only use EUR accounts for now");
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
        Posting cash = transaction.getPostings().getFirst();
        return new TradeResponse(
                t.getId(),
                transaction.getId(),
                transaction.getOccurredOn(),
                t.getSide(),
                t.getInstrument().getId(),
                cash.getAccount().getId(),
                Rounding.quantity(t.getQuantity()),
                Rounding.money(t.getAmount()),
                Rounding.money(t.getFees()),
                Rounding.money(t.getTaxes()),
                Rounding.price(t.getAmount().divide(t.getQuantity(), Rounding.PRECISION)),
                Rounding.money(cash.getAmount().abs()),
                transaction.getNote());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return Objects.requireNonNullElse(value, ZERO);
    }
}
