package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.AccountType;
import java.math.BigDecimal;

public record AccountResponse(
        Long id,
        String name,
        AccountType type,
        String currency,
        String institution,
        String note,
        String iban,
        boolean archived,
        BigDecimal balance) {}
