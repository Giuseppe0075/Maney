package com.giuseppesica.maney.marketdata.model;

import java.io.Serializable;
import java.time.LocalDate;

public record DailyPriceId(Long instrumentId, LocalDate priceDate) implements Serializable {}
