package com.giuseppesica.maney.bankimport.dto;

import java.time.Instant;

/** A statement sent from a phone and not imported yet. */
public record SharedStatementResponse(Long id, Instant receivedAt) {}
