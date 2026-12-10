package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Closing price of one trading day, {@code date} in the exchange's own time zone. */
public record DailyClose(LocalDate date, BigDecimal close, String currency) {}
