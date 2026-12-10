package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakeFxRateProvider;
import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakePriceProvider;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.marketdata.service.Quote;
import com.giuseppesica.maney.marketdata.service.ReferenceRate;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Market data switched on, so the real configuration, schedules and listeners run, but with fake providers marked
 * {@code @Primary}: the Yahoo and ECB beans exist and are never called.
 */
@SpringBootTest(
        properties = {
            TestUsers.ALLOW_LIST,
            "maney.market-data.enabled=true",
            // Only the startup run of the quote job happens during the test.
            "maney.market-data.refresh-interval=1h"
        })
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, MarketDataJobsIntegrationTest.PrimaryFakes.class})
class MarketDataJobsIntegrationTest {

    private static final LocalDate RATE_DAY = LocalDate.of(2025, 6, 2);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakePriceProvider prices;

    @Autowired
    private FakeFxRateProvider fx;

    @Autowired
    private PriceService priceService;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private FxRateRepository fxRates;

    @Test
    void creatingAnInstrumentLoadsItsQuoteAndHistoryInTheBackground() throws Exception {
        prices.quotes.put(
                "BG.AS",
                new Quote("BG.AS", new BigDecimal("50.5"), "EUR", null, Instant.parse("2026-12-10T10:00:00Z")));
        prices.history.put(
                "BG.AS",
                List.of(
                        new DailyClose(LocalDate.of(2024, 1, 2), new BigDecimal("40"), "EUR"),
                        new DailyClose(LocalDate.of(2024, 1, 3), new BigDecimal("41"), "EUR")));
        Api.User user = new Api(mvc).newUser();

        long id = id(user.post("/api/instruments", """
                        {"isin":"IE00B4L5Y983","name":"Background","symbol":"BG.AS","currency":"EUR","assetClass":"EQUITY"}""").andExpect(status().isCreated()));

        awaitTrue(() -> !priceService.latest(List.of(id)).isEmpty()
                && dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id).size() == 3);
        assertThat(priceService.latest(List.of(id)).get(id).price()).isEqualByComparingTo("50.5");
    }

    @Test
    void missingFxRatesAreLoadedAtStartup() {
        awaitTrue(() -> fxRates.latestDate().isPresent());
        assertThat(fx.requestedFrom).first().isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(priceService.toEur(new BigDecimal("110"), "USD", RATE_DAY))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("100"));
    }

    private static void awaitTrue(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("condition not met in time").isBefore(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PrimaryFakes {

        @Bean
        @Primary
        FakePriceProvider primaryFakePriceProvider() {
            return new FakePriceProvider();
        }

        @Bean
        @Primary
        FakeFxRateProvider primaryFakeFxRateProvider() {
            FakeFxRateProvider fx = new FakeFxRateProvider();
            fx.rates.add(new ReferenceRate(RATE_DAY, "USD", new BigDecimal("1.1")));
            return fx;
        }
    }
}
