package com.giuseppesica.maney.marketdata.model;

import java.io.Serializable;
import java.time.LocalDate;

public record FxRateId(LocalDate rateDate, String currency) implements Serializable {}
