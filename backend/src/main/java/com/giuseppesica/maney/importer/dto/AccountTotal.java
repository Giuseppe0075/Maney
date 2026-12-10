package com.giuseppesica.maney.importer.dto;

import java.math.BigDecimal;

/** Net amount the imported rows add to an account, to compare with the spreadsheet. */
public record AccountTotal(String account, BigDecimal net) {}
