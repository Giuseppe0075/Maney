package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.CategoryRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository.CountedAmount;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.marketdata.service.EurRates;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse.CategoryRow;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse.SubcategoryRow;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The income/expense pivot (the sheet's "E/U" tab): counted transactions only, per month and category, in EUR
 * (docs/phase-4-reporting.md, {@code GET /reports/cash-flow}). Income and expenses are kept apart: a category with both
 * has a row for each.
 */
@Service
@Transactional(readOnly = true)
public class CashFlowService {

    static final int MAX_MONTHS = 120;

    private static final Comparator<String> NAMES_NULL_LAST = Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);

    /** One row of the pivot: {@code categoryId} is a top-level category, or null for the uncategorized. */
    private record Side(TransactionKind kind, Long categoryId) {}

    private final PostingRepository postings;
    private final CategoryRepository categories;
    private final AccountRepository accounts;
    private final PriceService priceService;
    private final Clock clock;

    public CashFlowService(
            PostingRepository postings,
            CategoryRepository categories,
            AccountRepository accounts,
            PriceService priceService,
            Clock clock) {
        this.postings = postings;
        this.categories = categories;
        this.accounts = accounts;
        this.priceService = priceService;
        this.clock = clock;
    }

    /**
     * Months from {@code fromParam} to {@code toParam} ({@code yyyy-MM}); {@code to} defaults to the current month and
     * {@code from} to January of {@code to}'s year.
     */
    public CashFlowResponse cashFlow(Long userId, String fromParam, String toParam) {
        return cashFlow(userId, fromParam, toParam, null);
    }

    /** Like {@link #cashFlow(Long, String, String)}, on one of the user's accounts when {@code accountId} isn't null. */
    public CashFlowResponse cashFlow(Long userId, String fromParam, String toParam, Long accountId) {
        if (accountId != null && accounts.findByUserIdAndId(userId, accountId).isEmpty()) {
            throw new NotFoundException("Account not found");
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
        YearMonth to = Optional.ofNullable(Months.parse(toParam, "to")).orElse(YearMonth.from(today));
        YearMonth from = Optional.ofNullable(Months.parse(fromParam, "from")).orElse(YearMonth.of(to.getYear(), 1));
        Months.requireRange(from, to, MAX_MONTHS);
        List<YearMonth> months = Months.between(from, to);
        int size = months.size();

        LocalDate start = from.atDay(1);
        LocalDate end = to.atEndOfMonth();
        List<CountedAmount> amounts = accountId == null
                ? postings.countedByCategoryAndDay(userId, start, end)
                : postings.countedByCategoryAndDayOnAccount(userId, accountId, start, end);
        EurRates rates = priceService.eurRates(
                amounts.stream().map(CountedAmount::getCurrency).collect(Collectors.toSet()), start, end);
        Map<Long, Category> byId = categories.findByUserId(userId).stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));

        // Exact EUR amounts per side of a top-level category and per subcategory (null = the parent itself).
        Map<Side, BigDecimal[]> topRows = new HashMap<>();
        Map<Side, Map<Long, BigDecimal[]>> subRows = new HashMap<>();
        for (CountedAmount amount : amounts) {
            Optional<BigDecimal> eur = rates.toEur(amount.getAmount(), amount.getCurrency(), amount.getDate());
            if (eur.isEmpty()) {
                continue;
            }
            int index = months.indexOf(YearMonth.from(amount.getDate()));
            Category category = amount.getCategoryId() == null ? null : byId.get(amount.getCategoryId());
            Long topId = category == null
                    ? null
                    : category.isTopLevel()
                            ? category.getId()
                            : category.getParent().getId();
            Side side = new Side(amount.getKind(), topId);
            add(topRows.computeIfAbsent(side, s -> zeros(size)), index, eur.get());
            if (topId != null) {
                Long subId = category.isTopLevel() ? null : category.getId();
                add(
                        subRows.computeIfAbsent(side, s -> new HashMap<>()).computeIfAbsent(subId, id -> zeros(size)),
                        index,
                        eur.get());
            }
        }

        List<CategoryRow> rows = new ArrayList<>();
        topRows.forEach((side, cells) -> {
            Long topId = side.categoryId();
            List<BigDecimal> rounded = round(cells);
            Category category = topId == null ? null : byId.get(topId);
            rows.add(new CategoryRow(
                    side.kind(),
                    topId,
                    category == null ? null : category.getName(),
                    category == null ? null : category.getEmoji(),
                    rounded,
                    total(rounded),
                    subcategories(subRows.getOrDefault(side, Map.of()), byId)));
        });
        rows.sort(Comparator.comparing(CategoryRow::total).thenComparing(CategoryRow::name, NAMES_NULL_LAST));

        return new CashFlowResponse(
                PriceService.BASE_CURRENCY,
                months.stream().map(YearMonth::toString).toList(),
                totals(rows, size),
                rows);
    }

    /**
     * The subcategory rows of a category, biggest expenses first. The "other" row (transactions on the category itself)
     * is listed only next to real subcategories: alone, it would repeat the category's own row.
     */
    private static List<SubcategoryRow> subcategories(Map<Long, BigDecimal[]> cellsBySub, Map<Long, Category> byId) {
        boolean hasRealSubcategory = cellsBySub.keySet().stream().anyMatch(id -> id != null);
        if (!hasRealSubcategory) {
            return List.of();
        }
        List<SubcategoryRow> rows = new ArrayList<>();
        cellsBySub.forEach((subId, cells) -> {
            List<BigDecimal> rounded = round(cells);
            Category sub = subId == null ? null : byId.get(subId);
            rows.add(new SubcategoryRow(
                    subId,
                    sub == null ? null : sub.getName(),
                    sub == null ? null : sub.getEmoji(),
                    rounded,
                    total(rounded)));
        });
        rows.sort(Comparator.comparing(SubcategoryRow::total).thenComparing(SubcategoryRow::name, NAMES_NULL_LAST));
        return rows;
    }

    /** Income/expense per month: the sums of the income rows and of the expense rows. */
    private static CashFlowResponse.Totals totals(List<CategoryRow> rows, int size) {
        BigDecimal[] income = zeros(size);
        BigDecimal[] expense = zeros(size);
        for (CategoryRow row : rows) {
            BigDecimal[] side = row.kind() == TransactionKind.INCOME ? income : expense;
            for (int i = 0; i < size; i++) {
                add(side, i, row.amounts().get(i));
            }
        }
        List<BigDecimal> incomes = round(income);
        List<BigDecimal> expenses = round(expense);
        List<BigDecimal> net = new ArrayList<>(size);
        List<BigDecimal> savingsRate = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            BigDecimal monthNet = incomes.get(i).add(expenses.get(i));
            net.add(monthNet);
            savingsRate.add(ReportRounding.ratio(monthNet, incomes.get(i)));
        }
        BigDecimal incomeTotal = total(incomes);
        BigDecimal expenseTotal = total(expenses);
        BigDecimal netTotal = incomeTotal.add(expenseTotal);
        return new CashFlowResponse.Totals(
                incomes,
                expenses,
                net,
                savingsRate,
                incomeTotal,
                expenseTotal,
                netTotal,
                ReportRounding.ratio(netTotal, incomeTotal));
    }

    private static BigDecimal[] zeros(int size) {
        BigDecimal[] cells = new BigDecimal[size];
        Arrays.fill(cells, ZERO);
        return cells;
    }

    private static void add(BigDecimal[] cells, int index, BigDecimal amount) {
        cells[index] = cells[index].add(amount);
    }

    private static List<BigDecimal> round(BigDecimal[] cells) {
        return Arrays.stream(cells).map(ReportRounding::money).toList();
    }

    /** Sum of cells already rounded to cents, so a row adds up to its total. */
    private static BigDecimal total(List<BigDecimal> rounded) {
        return rounded.stream().reduce(ZERO.setScale(2), BigDecimal::add);
    }
}
