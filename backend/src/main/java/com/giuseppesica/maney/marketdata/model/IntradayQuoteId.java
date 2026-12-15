package com.giuseppesica.maney.marketdata.model;

import java.io.Serializable;
import java.time.Instant;

public record IntradayQuoteId(Long instrumentId, Instant quotedAt) implements Serializable {}
