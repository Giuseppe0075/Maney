package com.giuseppesica.maney.investments.dto;

import com.giuseppesica.maney.investments.model.TradeSide;
import java.math.BigDecimal;
import java.time.LocalDate;

/** {@code unitPrice} = amount / quantity; {@code cashAmount} is the absolute value of the cash posting. */
public record TradeResponse(
        Long id,
        Long transactionId,
        LocalDate date,
        TradeSide side,
        Long instrumentId,
        Long accountId,
        BigDecimal quantity,
        BigDecimal amount,
        BigDecimal fees,
        BigDecimal taxes,
        BigDecimal unitPrice,
        BigDecimal cashAmount,
        String note) {}
