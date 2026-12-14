package com.giuseppesica.maney.planning.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.planning.dto.BudgetProgressResponse.Status;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class BudgetMathTest {

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    @Test
    void rolloverChainsUnspentAndOverspentMonths() {
        // 100 a month: 40 spent → 60 carried; 190 spent of 160 → −30 carried.
        assertThat(BudgetMath.carriedOver(bd("100"), List.of(bd("40")))).isEqualByComparingTo("60");
        assertThat(BudgetMath.carriedOver(bd("100"), List.of(bd("40"), bd("190"))))
                .isEqualByComparingTo("-30");
        assertThat(BudgetMath.carriedOver(bd("100"), List.of())).isEqualByComparingTo("0");
    }

    @Test
    void projectionExtrapolatesTheElapsedDays() {
        assertThat(BudgetMath.projected(bd("110.00"), 11, 31)).isEqualByComparingTo("310.00");
        assertThat(BudgetMath.projected(bd("100.00"), 30, 30)).isEqualByComparingTo("100.00");
        assertThat(BudgetMath.projected(bd("5.00"), 0, 31)).isEqualByComparingTo("5.00");
    }

    @Test
    void statusRules() {
        assertThat(BudgetMath.status(bd("100.01"), bd("100"), bd("100.01"))).isEqualTo(Status.OVER);
        assertThat(BudgetMath.status(bd("100"), bd("100"), bd("100"))).isEqualTo(Status.WARNING);
        assertThat(BudgetMath.status(bd("80"), bd("100"), bd("80"))).isEqualTo(Status.WARNING);
        assertThat(BudgetMath.status(bd("79.99"), bd("100"), bd("79.99"))).isEqualTo(Status.OK);
        assertThat(BudgetMath.status(bd("40"), bd("100"), bd("100.01"))).isEqualTo(Status.WARNING);
        // A budget eaten by last month's overspending: anything spent is over.
        assertThat(BudgetMath.status(bd("1"), bd("-20"), bd("1"))).isEqualTo(Status.OVER);
        assertThat(BudgetMath.pct(bd("1"), bd("-20"))).isNull();
    }
}
