package com.giuseppesica.maney.marketdata.service;

/**
 * Published inside the transaction that removes an instrument from a user's list, so other packages drop what they
 * keep about it for that user (e.g. an allocation target) in the same transaction.
 */
public record InstrumentRemovedEvent(Long userId, Long instrumentId) {}
