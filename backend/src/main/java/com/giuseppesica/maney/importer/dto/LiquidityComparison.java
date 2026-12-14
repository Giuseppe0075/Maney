package com.giuseppesica.maney.importer.dto;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * The sheet's liquidity at a month end next to Maney's (EUR). {@code difference} = maneyLiquidity − sheetLiquidity;
 * both Maney figures are null when an account's balance could not be converted to EUR (no exchange rate).
 */
public record LiquidityComparison(
        YearMonth month, BigDecimal sheetLiquidity, BigDecimal maneyLiquidity, BigDecimal difference) {}
