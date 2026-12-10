package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Conversion to EUR against real Postgres. Uses fake currency codes so other tests' rates cannot interfere. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class PriceServiceIntegrationTest {

    @Autowired
    private PriceService priceService;

    @Autowired
    private FxRateRepository fxRates;

    @Test
    void convertsAtTheRateOfTheDateOrTheLastOneBefore() {
        fxRates.save(new FxRate(LocalDate.parse("2026-03-06"), "XPA", new BigDecimal("0.8")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-09"), "XPA", new BigDecimal("0.5")));

        // Rate = units of the currency per 1 EUR, so 8 XPA at 0.8 are 10 EUR.
        assertThat(priceService.toEur(new BigDecimal("8"), "XPA", LocalDate.parse("2026-03-06")))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("10"));
        // Saturday and Sunday use Friday's rate; Monday has its own.
        assertThat(priceService.toEur(new BigDecimal("8"), "XPA", LocalDate.parse("2026-03-08")))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("10"));
        assertThat(priceService.toEur(new BigDecimal("8"), "XPA", LocalDate.parse("2026-03-09")))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("16"));
        // Nothing on or before the date, or an unknown currency: no conversion.
        assertThat(priceService.toEur(new BigDecimal("8"), "XPA", LocalDate.parse("2026-03-05")))
                .isEmpty();
        assertThat(priceService.toEur(new BigDecimal("8"), "XPB", LocalDate.parse("2026-03-09")))
                .isEmpty();
    }

    @Test
    void euroIsReturnedUnchangedWithoutARate() {
        assertThat(priceService.toEur(new BigDecimal("12.345678"), "EUR", LocalDate.parse("2000-01-01")))
                .contains(new BigDecimal("12.345678"));
    }

    @Test
    void divisionsThatDoNotTerminateAreRoundedNotFailed() {
        fxRates.save(new FxRate(LocalDate.parse("2026-03-06"), "XPC", new BigDecimal("3")));

        assertThat(priceService.toEur(BigDecimal.ONE, "XPC", LocalDate.parse("2026-03-06")))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("0.33333333333333333333"));
    }
}
