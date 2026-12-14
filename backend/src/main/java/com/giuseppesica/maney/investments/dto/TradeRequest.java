package com.giuseppesica.maney.investments.dto;

import com.giuseppesica.maney.investments.model.TradeSide;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A trade as the broker shows it: quantity and gross amount (without fees and taxes) in the cash account's currency.
 * {@code fees} and {@code taxes} default to 0; taxes are only allowed on sells. Amounts have up to 4 decimals (brokers
 * show fractional-share amounts that way) and at most 13 integer digits, so the cash posting (amount + fees) always
 * fits numeric(19,4). Without {@code accountId} the trade moves no
 * money: it only builds the position (for purchases already booked as expenses).
 */
public record TradeRequest(
        @NotNull LocalDate date,
        @NotNull TradeSide side,
        @NotNull Long instrumentId,
        Long accountId,

        @NotNull @Positive @Digits(integer = 16, fraction = 8)
        BigDecimal quantity,

        @NotNull @Positive @Digits(integer = 13, fraction = 4)
        BigDecimal amount,

        @PositiveOrZero @Digits(integer = 13, fraction = 4) BigDecimal fees,
        @PositiveOrZero @Digits(integer = 13, fraction = 4) BigDecimal taxes,
        @Size(max = 255) String note) {}
