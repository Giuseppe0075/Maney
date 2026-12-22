package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.illiquidasset.dto.IlliquidAssetDto;
import com.giuseppesica.maney.illiquidasset.service.IlliquidAssetService;
import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.service.HoldingsService;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository.MonthlyChange;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.service.EurRates;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse.InstrumentValue;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse.Reference;
import com.giuseppesica.maney.reporting.dto.NetWorthHistoryResponse.SheetMonth;
import com.giuseppesica.maney.reporting.dto.NetWorthResponse;
import com.giuseppesica.maney.reporting.dto.NetWorthResponse.AllocationEntry;
import com.giuseppesica.maney.reporting.dto.NetWorthResponse.OtherAsset;
import com.giuseppesica.maney.reporting.model.NetWorthReference;
import com.giuseppesica.maney.reporting.model.NetWorthReferenceRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Net worth now and at every month end (docs/phase-4-reporting.md). Computed on request from postings, trades and
 * prices; nothing is stored.
 */
@Service
@Transactional(readOnly = true)
public class NetWorthService {

    static final int MAX_HISTORY_MONTHS = 240;

    private final AccountRepository accounts;
    private final PostingRepository postings;
    private final TradeRepository trades;
    private final PriceService priceService;
    private final HoldingsService holdingsService;
    private final IlliquidAssetService illiquidAssets;
    private final NetWorthReferenceRepository references;
    private final Clock clock;

    public NetWorthService(
            AccountRepository accounts,
            PostingRepository postings,
            TradeRepository trades,
            PriceService priceService,
            HoldingsService holdingsService,
            IlliquidAssetService illiquidAssets,
            NetWorthReferenceRepository references,
            Clock clock) {
        this.accounts = accounts;
        this.postings = postings;
        this.trades = trades;
        this.priceService = priceService;
        this.holdingsService = holdingsService;
        this.illiquidAssets = illiquidAssets;
        this.references = references;
        this.clock = clock;
    }

    /** Today's net worth, positions valued at the latest quotes like {@code /holdings}. */
    public NetWorthResponse current(Long userId) {
        LocalDate today = today();

        Map<Long, BigDecimal> balances = balancesAsOf(userId, today);
        List<NetWorthResponse.AccountBalance> accountRows = new ArrayList<>();
        for (Account a : accounts.findByUserIdOrderByArchivedAscNameAsc(userId)) {
            BigDecimal balance = balances.getOrDefault(a.getId(), ZERO);
            if (a.isArchived() && balance.signum() == 0) {
                continue;
            }
            accountRows.add(new NetWorthResponse.AccountBalance(
                    a.getId(),
                    a.getName(),
                    a.getType(),
                    a.getCurrency(),
                    Money.display(balance, a.getCurrency()),
                    priceService
                            .toEur(balance, a.getCurrency(), today)
                            .map(ReportRounding::money)
                            .orElse(null)));
        }
        BigDecimal liquidity = sum(accountRows.stream().map(NetWorthResponse.AccountBalance::balanceEur));

        HoldingsResponse holdings = holdingsService.holdings(userId, false);
        List<HoldingsResponse.Position> valued = holdings.positions().stream()
                .filter(p -> p.marketValue() != null)
                .toList();
        BigDecimal marketValue = sum(valued.stream().map(HoldingsResponse.Position::marketValue));
        // Same meanings as the holdings totals: the cost of the valued positions, the open positions without a value.
        BigDecimal costBasis = holdings.totals().costBasis();
        BigDecimal estimatedTax = sum(valued.stream().map(HoldingsResponse.Position::estimatedTax));
        int missingPrices = holdings.totals().missingPrices();

        List<OtherAsset> otherItems = illiquidAssets.getIlliquidAssets(userId).stream()
                .map(a -> new OtherAsset(a.getId(), a.getName(), otherAssetValue(a, today)))
                .toList();
        BigDecimal otherTotal = sum(otherItems.stream().map(OtherAsset::value));

        BigDecimal total = liquidity.add(marketValue).add(otherTotal);

        Map<String, BigDecimal> parts = new LinkedHashMap<>();
        parts.put("LIQUIDITY", liquidity);
        valued.stream()
                .collect(Collectors.groupingBy(
                        p -> p.assetClass().name(),
                        LinkedHashMap::new,
                        Collectors.reducing(ZERO, HoldingsResponse.Position::marketValue, BigDecimal::add)))
                .forEach(parts::put);
        parts.put("OTHER_ASSETS", otherTotal);
        List<AllocationEntry> allocation = parts.entrySet().stream()
                .filter(e -> e.getValue().signum() != 0)
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .map(e -> new AllocationEntry(e.getKey(), e.getValue(), ReportRounding.ratio(e.getValue(), total)))
                .toList();

        return new NetWorthResponse(
                today,
                PriceService.BASE_CURRENCY,
                holdings.lastQuoteAt(),
                false,
                total,
                total.subtract(estimatedTax),
                new NetWorthResponse.Liquidity(liquidity, accountRows),
                new NetWorthResponse.Investments(
                        marketValue, costBasis, marketValue.subtract(costBasis), estimatedTax, missingPrices),
                new NetWorthResponse.OtherAssets(otherTotal, otherItems),
                allocation);
    }

    /**
     * The user's liquidity at the end of {@code date} in EUR: every account's balance (archived ones included)
     * converted at the ECB rate on or before that day, rounded to cents per account (as in the history), then summed.
     * Empty when a non-zero balance has no rate at that date.
     */
    public Optional<BigDecimal> liquidityAt(Long userId, LocalDate date) {
        Map<Long, String> currencies = accountCurrencies(userId);
        BigDecimal total = ZERO.setScale(2);
        for (Map.Entry<Long, BigDecimal> balance : balancesAsOf(userId, date).entrySet()) {
            if (balance.getValue().signum() == 0) {
                continue;
            }
            Optional<BigDecimal> eur = priceService.toEur(balance.getValue(), currencies.get(balance.getKey()), date);
            if (eur.isEmpty()) {
                return Optional.empty();
            }
            total = total.add(ReportRounding.money(eur.get()));
        }
        return Optional.of(total);
    }

    /**
     * {@link #liquidityAt} at the last day of each of {@code months}, in one pass: one query for the monthly movements
     * of every account and one load of the FX rates, whatever the number of months. Same rules: archived accounts
     * count, each account is rounded to cents, and a month is empty when a non-zero balance has no rate at its end.
     */
    public Map<YearMonth, Optional<BigDecimal>> liquidityAtMonthEnds(Long userId, Collection<YearMonth> months) {
        Map<YearMonth, Optional<BigDecimal>> result = new TreeMap<>();
        if (months.isEmpty()) {
            return result;
        }
        List<YearMonth> sorted = months.stream().distinct().sorted().toList();
        LocalDate start = sorted.getFirst().atDay(1);
        LocalDate end = sorted.getLast().atEndOfMonth();
        Map<Long, String> currencies = accountCurrencies(userId);
        EurRates rates = priceService.eurRates(currencies.values(), start, end);
        List<MonthlyChange> changes = postings.monthlyChangesByUser(userId, end).stream()
                .sorted(Comparator.comparing(NetWorthService::monthOf))
                .toList();
        Map<Long, BigDecimal> balances = new HashMap<>();
        int next = 0;
        for (YearMonth month : sorted) {
            while (next < changes.size() && !monthOf(changes.get(next)).isAfter(month)) {
                MonthlyChange change = changes.get(next++);
                balances.merge(change.getAccountId(), change.getAmount(), BigDecimal::add);
            }
            LocalDate date = month.atEndOfMonth();
            Optional<BigDecimal> total = Optional.of(ZERO.setScale(2));
            for (Map.Entry<Long, BigDecimal> balance : balances.entrySet()) {
                if (balance.getValue().signum() == 0) {
                    continue;
                }
                Optional<BigDecimal> eur = rates.toEur(balance.getValue(), currencies.get(balance.getKey()), date);
                if (eur.isEmpty()) {
                    total = Optional.empty();
                    break;
                }
                total = total.map(t -> t.add(ReportRounding.money(eur.get())));
            }
            result.put(month, total);
        }
        return result;
    }

    /**
     * One entry per month from {@code fromParam} to {@code toParam} ({@code yyyy-MM}), each valued at the end of the
     * month (today for the current one). The postings, trades, closes and FX rates of the whole range are loaded once.
     */
    public NetWorthHistoryResponse history(Long userId, String fromParam, String toParam) {
        LocalDate today = today();
        YearMonth current = YearMonth.from(today);
        YearMonth requestedFrom = Months.parse(fromParam, "from");
        YearMonth to = Optional.ofNullable(Months.parse(toParam, "to")).orElse(current);
        if (to.isAfter(current) || (requestedFrom != null && requestedFrom.isAfter(current))) {
            throw new BadRequestException("The history cannot include future months");
        }
        if (requestedFrom != null) {
            Months.requireRange(requestedFrom, to, MAX_HISTORY_MONTHS);
        }

        List<Trade> userTrades = trades.findAllByUserId(userId);
        Optional<LocalDate> firstDate = Stream.of(
                        postings.firstDateByUser(userId),
                        userTrades.stream()
                                .findFirst()
                                .map(t -> t.getTransaction().getOccurredOn()))
                .flatMap(Optional::stream)
                .min(Comparator.naturalOrder());
        // Monthly movements per account, oldest first.
        LocalDate end = Months.valuationDate(to, today);
        List<MonthlyChange> changes = postings.monthlyChangesByUser(userId, end).stream()
                .sorted(Comparator.comparing(NetWorthService::monthOf))
                .toList();
        Optional<YearMonth> accountsFrom = firstMonthWithMoney(changes);
        String knownFrom = accountsFrom.map(YearMonth::toString).orElse(null);

        YearMonth from = requestedFrom;
        List<SheetMonth> earlier = List.of();
        if (from == null) {
            // The default starts at the first data, within the longest range allowed.
            YearMonth earliest = to.minusMonths(MAX_HISTORY_MONTHS - 1);
            from = firstDate.map(YearMonth::from).orElse(current);
            if (from.isBefore(earliest)) {
                from = earliest;
            }
            YearMonth lastUnknown = accountsFrom.orElse(current).minusMonths(1);
            earlier = sheetMonths(userId, earliest, lastUnknown.isAfter(to) ? to : lastUnknown);
        }
        if (firstDate.isEmpty() || from.isAfter(to)) {
            return new NetWorthHistoryResponse(PriceService.BASE_CURRENCY, List.of(), knownFrom, earlier);
        }

        LocalDate start = from.atDay(1);
        Map<Long, String> currencies = accountCurrencies(userId);
        EurRates rates = priceService.eurRates(currencies.values(), start, end);
        Valuation valuation = Valuation.load(userTrades, priceService, start, today);
        List<Instrument> instruments = valuation.instruments().values().stream()
                .sorted(Comparator.comparing(Instrument::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        Map<YearMonth, NetWorthReference> referenceByMonth =
                references.findByUserIdAndMonthBetweenOrderByMonth(userId, start, to.atDay(1)).stream()
                        .collect(Collectors.toMap(r -> YearMonth.from(r.getMonth()), Function.identity()));

        // The movements accumulate into running balances month by month.
        Map<Long, BigDecimal> balances = new HashMap<>();
        int next = 0;

        List<NetWorthHistoryResponse.Month> months = new ArrayList<>();
        for (YearMonth month : Months.between(from, to)) {
            while (next < changes.size() && !monthOf(changes.get(next)).isAfter(month)) {
                MonthlyChange change = changes.get(next++);
                balances.merge(change.getAccountId(), change.getAmount(), BigDecimal::add);
            }
            LocalDate date = Months.valuationDate(month, today);
            BigDecimal liquidity = ZERO.setScale(2);
            for (Map.Entry<Long, BigDecimal> balance : balances.entrySet()) {
                Optional<BigDecimal> eur = rates.toEur(balance.getValue(), currencies.get(balance.getKey()), date);
                if (eur.isPresent()) {
                    liquidity = liquidity.add(ReportRounding.money(eur.get()));
                }
            }

            BigDecimal investments = ZERO.setScale(2);
            BigDecimal invested = ZERO.setScale(2);
            List<InstrumentValue> rows = new ArrayList<>();
            for (Instrument instrument : instruments) {
                Valuation.Valued valued = valuation.valueAt(instrument.getId(), date);
                if (!valued.isOpen()) {
                    continue;
                }
                if (valued.value() != null) {
                    investments = investments.add(valued.value());
                    invested = invested.add(valued.cost());
                }
                rows.add(new InstrumentValue(
                        instrument.getId(),
                        instrument.getName(),
                        ReportRounding.quantity(valued.position().quantity()),
                        valued.value(),
                        valued.estimated()));
            }

            NetWorthReference reference = referenceByMonth.get(month);
            months.add(new NetWorthHistoryResponse.Month(
                    month.toString(),
                    date,
                    month.equals(current),
                    liquidity,
                    investments,
                    invested,
                    investments.subtract(invested),
                    liquidity.add(investments),
                    rows,
                    reference == null
                            ? null
                            : new Reference(
                                    ReportRounding.money(reference.getLiquidity()),
                                    ReportRounding.money(reference.getInvestments()),
                                    ReportRounding.money(reference.getInvested()),
                                    ReportRounding.money(reference.getTotal()))));
        }
        return new NetWorthHistoryResponse(PriceService.BASE_CURRENCY, months, knownFrom, earlier);
    }

    /** The first month that ends with a balance other than zero in an account; {@code changes} are in order of month. */
    private static Optional<YearMonth> firstMonthWithMoney(List<MonthlyChange> changes) {
        Map<Long, BigDecimal> balances = new HashMap<>();
        for (int i = 0; i < changes.size(); i++) {
            MonthlyChange change = changes.get(i);
            balances.merge(change.getAccountId(), change.getAmount(), BigDecimal::add);
            YearMonth month = monthOf(change);
            boolean monthEnds =
                    i == changes.size() - 1 || !monthOf(changes.get(i + 1)).equals(month);
            if (monthEnds && balances.values().stream().anyMatch(b -> b.signum() != 0)) {
                return Optional.of(month);
            }
        }
        return Optional.empty();
    }

    /** The sheet's month ends from {@code from} to {@code to}, both included, oldest first. */
    private List<SheetMonth> sheetMonths(Long userId, YearMonth from, YearMonth to) {
        return references.findByUserIdAndMonthBetweenOrderByMonth(userId, from.atDay(1), to.atDay(1)).stream()
                .map(r -> new SheetMonth(
                        YearMonth.from(r.getMonth()).toString(),
                        ReportRounding.money(r.getLiquidity()),
                        ReportRounding.money(r.getInvestments()),
                        ReportRounding.money(r.getInvested()),
                        ReportRounding.money(r.getTotal())))
                .toList();
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
    }

    private Map<Long, BigDecimal> balancesAsOf(Long userId, LocalDate date) {
        return postings.balancesByUserAsOf(userId, date).stream()
                .collect(Collectors.toMap(
                        PostingRepository.AccountBalance::getAccountId, PostingRepository.AccountBalance::getBalance));
    }

    private Map<Long, String> accountCurrencies(Long userId) {
        return accounts.findByUserIdOrderByArchivedAscNameAsc(userId).stream()
                .collect(Collectors.toMap(Account::getId, Account::getCurrency));
    }

    private BigDecimal otherAssetValue(IlliquidAssetDto asset, LocalDate today) {
        return priceService
                .toEur(asset.getEstimatedValue(), asset.getCurrency(), today)
                .map(ReportRounding::money)
                .orElse(null);
    }

    private static YearMonth monthOf(MonthlyChange change) {
        return YearMonth.of(change.getYear(), change.getMonth());
    }

    /** Sum of the non-null values, rounded to cents; zero when there are none. */
    private static BigDecimal sum(Stream<BigDecimal> values) {
        return ReportRounding.money(values.filter(Objects::nonNull).reduce(ZERO, BigDecimal::add));
    }
}
