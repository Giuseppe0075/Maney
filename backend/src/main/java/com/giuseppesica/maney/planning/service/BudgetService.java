package com.giuseppesica.maney.planning.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.ledger.service.CategoryService;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.planning.dto.BudgetProgressResponse;
import com.giuseppesica.maney.planning.dto.BudgetProgressResponse.Item;
import com.giuseppesica.maney.planning.dto.BudgetRequest;
import com.giuseppesica.maney.planning.dto.BudgetResponse;
import com.giuseppesica.maney.planning.model.Budget;
import com.giuseppesica.maney.planning.model.BudgetRepository;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse.CategoryRow;
import com.giuseppesica.maney.reporting.dto.CashFlowResponse.SubcategoryRow;
import com.giuseppesica.maney.reporting.service.CashFlowService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Monthly budgets (docs/phase-6-planning.md). "Spent" comes from {@link CashFlowService}, so a budget's figure is the
 * category's expense cell of {@code /reports/cash-flow} for the same month (negated), and the total budget's is the month's
 * {@code expense}.
 */
@Service
@Transactional
public class BudgetService {

    static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    /** Rollover chains at most this many months back (the cash-flow report's range limit). */
    static final int MAX_ROLLOVER_MONTHS = 120;

    private static final Comparator<String> NAMES_NULL_FIRST = Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER);

    private final BudgetRepository budgets;
    private final CategoryService categoryService;
    private final CashFlowService cashFlowService;
    private final PlanningLock planningLock;
    private final Clock clock;

    public BudgetService(
            BudgetRepository budgets,
            CategoryService categoryService,
            CashFlowService cashFlowService,
            PlanningLock planningLock,
            Clock clock) {
        this.budgets = budgets;
        this.categoryService = categoryService;
        this.cashFlowService = cashFlowService;
        this.planningLock = planningLock;
        this.clock = clock;
    }

    /** The total budget first, then by category name and first month. */
    @Transactional(readOnly = true)
    public List<BudgetResponse> list(Long userId) {
        return budgets.findByUserId(userId).stream()
                .sorted(Comparator.comparing((Budget b) -> categoryName(b), NAMES_NULL_FIRST)
                        .thenComparing(Budget::getFromMonth))
                .map(BudgetService::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public BudgetResponse get(Long userId, Long id) {
        return toResponse(findOwned(userId, id));
    }

    /** Takes the planning lock so two simultaneous requests cannot both pass the overlap check. */
    public BudgetResponse create(Long userId, BudgetRequest request) {
        planningLock.lock(userId);
        Budget budget = new Budget(userId);
        apply(userId, budget, request);
        budget.setRollover(Boolean.TRUE.equals(request.rollover()));
        return toResponse(budgets.save(budget));
    }

    /** {@code rollover} keeps its value when null. */
    public BudgetResponse update(Long userId, Long id, BudgetRequest request) {
        planningLock.lock(userId);
        Budget budget = findOwned(userId, id);
        apply(userId, budget, request);
        if (request.rollover() != null) {
            budget.setRollover(request.rollover());
        }
        return toResponse(budget);
    }

    public void delete(Long userId, Long id) {
        budgets.delete(findOwned(userId, id));
    }

    /** The budgets covering {@code monthParam} ({@code yyyy-MM}, default the current month) and how they are going. */
    @Transactional(readOnly = true)
    public BudgetProgressResponse progress(Long userId, String monthParam) {
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));
        YearMonth thisMonth = YearMonth.from(today);
        YearMonth month =
                monthParam == null || monthParam.isBlank() ? thisMonth : parseMonth(monthParam.trim(), "month");
        int daysInMonth = month.lengthOfMonth();
        int elapsed = elapsedDays(month, today);

        List<Budget> active = budgets.findByUserId(userId).stream()
                .filter(b -> b.covers(month))
                .toList();
        if (active.isEmpty()) {
            return new BudgetProgressResponse(
                    month.toString(), PriceService.BASE_CURRENCY, daysInMonth, elapsed, List.of());
        }

        YearMonth earliest = month.minusMonths(MAX_ROLLOVER_MONTHS - 1L);
        YearMonth start = active.stream()
                .filter(Budget::isRollover)
                .map(b -> later(b.from(), earliest))
                .min(Comparator.naturalOrder())
                .orElse(month);
        CashFlowResponse cashFlow = cashFlowService.cashFlow(userId, start.toString(), month.toString());
        List<String> months = cashFlow.months();
        int current = months.indexOf(month.toString());

        List<Item> items = new ArrayList<>();
        for (Budget budget : active) {
            BigDecimal amount = BudgetMath.money(budget.getAmount());
            BigDecimal carried = ZERO.setScale(2);
            if (budget.isRollover()) {
                // Complete months pass on what they actually spent and the current month what it is projected to
                // spend; later months (viewing a future month) are not over yet, so they pass the carry on unchanged.
                List<BigDecimal> spentBefore = new ArrayList<>();
                for (int i = months.indexOf(later(budget.from(), start).toString()); i < current; i++) {
                    YearMonth before = YearMonth.parse(months.get(i));
                    if (before.isAfter(thisMonth)) {
                        break;
                    }
                    spentBefore.add(BudgetMath.projected(
                            spent(cashFlow, budget, i), elapsedDays(before, today), before.lengthOfMonth()));
                }
                carried = BudgetMath.money(BudgetMath.carriedOver(amount, spentBefore));
            }
            BigDecimal effective = amount.add(carried);
            BigDecimal spent = spent(cashFlow, budget, current);
            BigDecimal projected = BudgetMath.projected(spent, elapsed, daysInMonth);
            Category category = budget.getCategory();
            items.add(new Item(
                    budget.getId(),
                    category == null ? null : category.getId(),
                    category == null ? null : category.getName(),
                    category == null ? null : category.getEmoji(),
                    amount,
                    carried,
                    effective,
                    spent,
                    effective.subtract(spent),
                    BudgetMath.pct(spent, effective),
                    projected,
                    BudgetMath.status(spent, effective, projected)));
        }
        items.sort(Comparator.comparing(Item::name, NAMES_NULL_FIRST).thenComparing(Item::budgetId));
        return new BudgetProgressResponse(month.toString(), PriceService.BASE_CURRENCY, daysInMonth, elapsed, items);
    }

    /** All days for a past month, today's day for the current month, 0 for a future month. */
    private static int elapsedDays(YearMonth month, LocalDate today) {
        YearMonth thisMonth = YearMonth.from(today);
        if (month.isBefore(thisMonth)) {
            return month.lengthOfMonth();
        }
        return month.equals(thisMonth) ? today.getDayOfMonth() : 0;
    }

    /**
     * The budget's spending in month {@code index} of the report: the category's expense cell negated (a subcategory's
     * row if the category was later moved under another one); its income doesn't lower it, or the month's expense total for the total budget.
     */
    private static BigDecimal spent(CashFlowResponse cashFlow, Budget budget, int index) {
        if (budget.getCategory() == null) {
            return cashFlow.totals().expense().get(index).negate();
        }
        Long categoryId = budget.getCategory().getId();
        for (CategoryRow row : cashFlow.categories()) {
            if (row.kind() != TransactionKind.EXPENSE) {
                continue;
            }
            if (categoryId.equals(row.categoryId())) {
                return row.amounts().get(index).negate();
            }
            for (SubcategoryRow sub : row.subcategories()) {
                if (categoryId.equals(sub.categoryId())) {
                    return sub.amounts().get(index).negate();
                }
            }
        }
        return ZERO.setScale(2);
    }

    private void apply(Long userId, Budget budget, BudgetRequest request) {
        Category category = null;
        if (request.categoryId() != null) {
            category = categoryService.findOwned(userId, request.categoryId());
            if (!category.isTopLevel()) {
                throw new BadRequestException(
                        ErrorCode.BUDGET_SUBCATEGORY, "Budgets are set on top-level categories, not on subcategories");
            }
        }
        YearMonth from = parseMonth(request.fromMonth(), "fromMonth");
        YearMonth to = request.toMonth() == null ? null : parseMonth(request.toMonth(), "toMonth");
        if (to != null && to.isBefore(from)) {
            throw new BadRequestException(ErrorCode.BUDGET_MONTHS, "toMonth must not be before fromMonth");
        }
        Long categoryId = category == null ? null : category.getId();
        boolean overlaps = budgets.findByUserId(userId).stream()
                .filter(other -> !Objects.equals(other.getId(), budget.getId()))
                .filter(other -> Objects.equals(
                        other.getCategory() == null ? null : other.getCategory().getId(), categoryId))
                .anyMatch(other -> overlap(from, to, other.from(), other.to()));
        if (overlaps) {
            throw new ConflictException(
                    ErrorCode.BUDGET_OVERLAP,
                    category == null
                            ? "A total budget already covers some of these months"
                            : "A budget for this category already covers some of these months");
        }
        budget.setCategory(category);
        budget.setAmount(request.amount());
        budget.setFromMonth(from.atDay(1));
        budget.setToMonth(to == null ? null : to.atDay(1));
    }

    private static boolean overlap(YearMonth aFrom, YearMonth aTo, YearMonth bFrom, YearMonth bTo) {
        return (bTo == null || !aFrom.isAfter(bTo)) && (aTo == null || !bFrom.isAfter(aTo));
    }

    private static YearMonth parseMonth(String value, String name) {
        try {
            return YearMonth.parse(value);
        } catch (DateTimeParseException e) {
            throw new BadRequestException(ErrorCode.INVALID_MONTH, name + " must be a month like 2026-01");
        }
    }

    private static YearMonth later(YearMonth a, YearMonth b) {
        return a.isAfter(b) ? a : b;
    }

    private Budget findOwned(Long userId, Long id) {
        return budgets.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Budget not found"));
    }

    private static String categoryName(Budget b) {
        return b.getCategory() == null ? null : b.getCategory().getName();
    }

    private static BudgetResponse toResponse(Budget b) {
        Category category = b.getCategory();
        return new BudgetResponse(
                b.getId(),
                category == null ? null : category.getId(),
                category == null ? null : category.getName(),
                category == null ? null : category.getEmoji(),
                BudgetMath.money(b.getAmount()),
                PriceService.BASE_CURRENCY,
                b.from().toString(),
                b.to() == null ? null : b.to().toString(),
                b.isRollover());
    }
}
