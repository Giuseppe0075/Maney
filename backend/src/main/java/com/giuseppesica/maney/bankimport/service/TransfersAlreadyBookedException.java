package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.util.List;
import java.util.Map;

/**
 * The commit found accepted transfer rows whose other side is already in the ledger. Unlike other conflicts it does
 * not roll back: those rows are saved as duplicates, so the user sees them and can commit again.
 */
public class TransfersAlreadyBookedException extends ConflictException {
    public TransfersAlreadyBookedException(String message, List<Integer> rowNumbers) {
        super(ErrorCode.TRANSFER_ALREADY_BOOKED, message, Map.of("rowNumbers", rowNumbers));
    }
}
