package com.giuseppesica.maney.demo.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.service.BankImportService;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.importer.dto.ImportReport;
import com.giuseppesica.maney.importer.dto.TradeImportReport;
import com.giuseppesica.maney.importer.service.SheetImportService;
import com.giuseppesica.maney.importer.service.TradeImportService;
import com.giuseppesica.maney.ledger.dto.AccountRequest;
import com.giuseppesica.maney.ledger.dto.AccountResponse;
import com.giuseppesica.maney.ledger.dto.BalanceRequest;
import com.giuseppesica.maney.ledger.dto.CategoryResponse;
import com.giuseppesica.maney.ledger.model.AccountType;
import com.giuseppesica.maney.ledger.service.AccountService;
import com.giuseppesica.maney.ledger.service.CategoryService;
import com.giuseppesica.maney.planning.dto.AllocationTargetsRequest;
import com.giuseppesica.maney.planning.dto.BudgetRequest;
import com.giuseppesica.maney.planning.service.AllocationService;
import com.giuseppesica.maney.planning.service.BudgetService;
import com.giuseppesica.maney.user.model.User;
import com.giuseppesica.maney.user.service.UserDataService;
import com.giuseppesica.maney.user.service.UserService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * Resets a demo account (maney.registration.demo-emails) to made-up data: it deletes everything, like "delete all my
 * data", then loads {@link DemoData} through the same importers a user would use, sets budgets and allocation targets,
 * and leaves a Revolut statement in review for trying the bank import and Jev.
 *
 * <p>Not one transaction: the trade import resolves instruments with no transaction open (it may go to the network),
 * so they are resolved by a dry run before anything is deleted. If a later step fails, the next reset starts again from
 * the delete.
 */
@Service
public class DemoService {

    private static final Logger log = LoggerFactory.getLogger(DemoService.class);
    /** Where "today" is for the users (dates in the ledger are local dates). */
    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    private final UserService userService;
    private final UserDataService userData;
    private final AccountService accounts;
    private final CategoryService categories;
    private final SheetImportService sheetImport;
    private final TradeImportService tradeImport;
    private final BankImportService bankImport;
    private final BudgetService budgets;
    private final AllocationService allocation;
    private final Clock clock;
    private final Map<String, NavigableMap<YearMonth, BigDecimal>> prices;
    /** Users whose reset is under way: a second request meanwhile does nothing. */
    private final Set<Long> resetting = ConcurrentHashMap.newKeySet();

    public DemoService(
            UserService userService,
            UserDataService userData,
            AccountService accounts,
            CategoryService categories,
            SheetImportService sheetImport,
            TradeImportService tradeImport,
            BankImportService bankImport,
            BudgetService budgets,
            AllocationService allocation,
            Clock clock) {
        this.userService = userService;
        this.userData = userData;
        this.accounts = accounts;
        this.categories = categories;
        this.sheetImport = sheetImport;
        this.tradeImport = tradeImport;
        this.bankImport = bankImport;
        this.budgets = budgets;
        this.allocation = allocation;
        this.clock = clock;
        this.prices = readPrices();
    }

    /**
     * @throws NotFoundException if the user is not a demo account (the feature does not exist for them)
     */
    public void reset(User user) {
        if (!userService.isDemo(user)) {
            throw new NotFoundException("Not a demo account");
        }
        Long userId = user.getId();
        if (!resetting.add(userId)) {
            return;
        }
        try {
            load(userId);
        } finally {
            resetting.remove(userId);
        }
    }

    private void load(Long userId) {
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));
        DemoData data = DemoData.generate(today, prices);

        // The ETFs are looked up by ISIN (maybe over the network): check before deleting anything.
        TradeImportReport check = tradeImport.importTrades(userId, null, data.trades(), true);
        if (!check.errors().isEmpty()) {
            log.warn("Demo reset of user id={} stopped before deleting: {}", userId, check.errors());
            throw new ServiceUnavailableException(
                    ErrorCode.MARKET_DATA_UNAVAILABLE, "The demo's ETFs cannot be looked up now, try again later");
        }

        userData.deleteAll(userId, UserDataService.CONFIRMATION);

        Map<String, Long> ids = new HashMap<>();
        ids.put(DemoData.CHECKING, account(userId, DemoData.CHECKING, AccountType.CHECKING, "Banca"));
        ids.put(DemoData.REVOLUT, account(userId, DemoData.REVOLUT, AccountType.CHECKING, "Revolut"));
        ids.put(DemoData.BROKER, account(userId, DemoData.BROKER, AccountType.BROKER, "Broker"));
        ids.put(DemoData.CASH, account(userId, DemoData.CASH, AccountType.CASH, null));

        ImportReport movements = sheetImport.importMovements(userId, data.movements(), false);
        if (!movements.errors().isEmpty()) {
            throw new IllegalStateException("Demo movements rejected: " + movements.errors());
        }
        data.openings().forEach((name, balance) -> {
            if (balance.signum() != 0) {
                accounts.setBalance(userId, ids.get(name), new BalanceRequest(balance, data.openingDate()));
            }
        });

        TradeImportReport trades = tradeImport.importTrades(userId, ids.get(DemoData.BROKER), data.trades(), false);
        if (!trades.errors().isEmpty()) {
            throw new IllegalStateException("Demo trades rejected: " + trades.errors());
        }

        Map<String, Long> categoryIds = categories.list(userId).stream()
                .collect(Collectors.toMap(CategoryResponse::name, CategoryResponse::id, (a, b) -> a));
        String from = DemoData.FIRST_MONTH.toString();
        budgets.create(userId, new BudgetRequest(null, new BigDecimal("1500.00"), from, null, false));
        budgets.create(
                userId, new BudgetRequest(categoryIds.get("Spesa"), new BigDecimal("400.00"), from, null, false));
        budgets.create(
                userId,
                new BudgetRequest(categoryIds.get("Mangiate e Bevute"), new BigDecimal("150.00"), from, null, true));
        budgets.create(
                userId, new BudgetRequest(categoryIds.get("Divertimento"), new BigDecimal("60.00"), from, null, false));
        allocation.replaceTargets(
                userId,
                new AllocationTargetsRequest(
                        List.of(
                                new AllocationTargetsRequest.Entry("EQUITY", new BigDecimal("75")),
                                new AllocationTargetsRequest.Entry("BOND", new BigDecimal("15")),
                                new AllocationTargetsRequest.Entry("COMMODITY", new BigDecimal("10"))),
                        new BigDecimal("10000.00")));

        byte[] statement = data.statement().getBytes(StandardCharsets.UTF_8);
        bankImport.upload(
                userId,
                ids.get(DemoData.REVOLUT),
                null,
                BankPreset.REVOLUT,
                "revolut-demo.csv",
                new ByteArrayInputStream(statement),
                statement.length);
        log.info(
                "Reset demo account id={} ({} movements, {} trades)",
                userId,
                movements.transactions(),
                trades.trades());
    }

    private Long account(Long userId, String name, AccountType type, String institution) {
        AccountResponse account =
                accounts.create(userId, new AccountRequest(name, type, "EUR", institution, null, null, false));
        return account.id();
    }

    /** {@code demo/prices.csv}: {@code isin,month,price}, monthly closes of the plan's ETFs (public market data). */
    private static Map<String, NavigableMap<YearMonth, BigDecimal>> readPrices() {
        try (InputStream in = new ClassPathResource("demo/prices.csv").getInputStream()) {
            Map<String, NavigableMap<YearMonth, BigDecimal>> table = new HashMap<>();
            new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .skip(1)
                    .map(line -> line.split(","))
                    .filter(cells -> cells.length == 3 && !cells[2].isBlank())
                    .forEach(cells -> table.computeIfAbsent(cells[0], k -> new TreeMap<>())
                            .put(YearMonth.parse(cells[1]), new BigDecimal(cells[2])));
            return table;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
