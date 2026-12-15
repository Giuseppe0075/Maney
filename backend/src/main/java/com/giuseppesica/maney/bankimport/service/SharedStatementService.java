package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.SharedStatementResponse;
import com.giuseppesica.maney.bankimport.model.SharedStatement;
import com.giuseppesica.maney.bankimport.model.SharedStatementRepository;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Statements sent from a phone with the upload key. They wait here until the user, logged in, imports them like any
 * other file ({@link BankImportService}) or discards them; nothing is read from them before that.
 */
@Service
public class SharedStatementService {

    /** A forgotten statement is never shown after this, and is deleted as soon as anyone opens or fills an inbox. */
    static final Duration MAX_AGE = Duration.ofDays(7);

    /** Per user; one more takes the place of the oldest. */
    static final int MAX_WAITING = 10;

    private final SharedStatementRepository statements;
    private final Clock clock;

    public SharedStatementService(SharedStatementRepository statements, Clock clock) {
        this.statements = statements;
        this.clock = clock;
    }

    /**
     * Keeps the file for the user.
     *
     * @throws BadRequestException if it is empty, over 5 MB, or plainly not text (a PDF or an Excel file)
     */
    @Transactional
    public void receive(Long userId, InputStream content, long declaredLength) {
        byte[] file = StatementText.readBytes(content, declaredLength);
        if (!looksLikeText(file)) {
            throw new BadRequestException(ErrorCode.CSV_INVALID, "The file is not a CSV");
        }
        statements.save(new SharedStatement(userId, file, clock.instant()));
        List<Long> tooMany = waiting(userId).stream()
                .skip(MAX_WAITING)
                .map(SharedStatementResponse::id)
                .toList();
        if (!tooMany.isEmpty()) {
            statements.deleteByUserIdAndIds(userId, tooMany);
        }
    }

    /** Newest first. Also deletes everyone's expired files: the app asks often, so no job is needed. */
    @Transactional
    public List<SharedStatementResponse> waiting(Long userId) {
        Instant oldest = oldest();
        statements.deleteReceivedBefore(oldest);
        return statements.findWaiting(userId, oldest);
    }

    @Transactional(readOnly = true)
    public byte[] content(Long userId, Long id) {
        return statements
                .findByUserIdAndIdAndReceivedAtGreaterThanEqual(userId, id, oldest())
                .orElseThrow(() -> new NotFoundException("Shared statement not found"))
                .getContent();
    }

    @Transactional
    public void delete(Long userId, Long id) {
        if (statements.deleteByUserIdAndIds(userId, List.of(id)) == 0) {
            throw new NotFoundException("Shared statement not found");
        }
    }

    private Instant oldest() {
        return clock.instant().minus(MAX_AGE);
    }

    /** PDFs start with their name; Excel files are zips, full of zero bytes, which a CSV never has. */
    private static boolean looksLikeText(byte[] file) {
        if (file.length >= 4 && file[0] == '%' && file[1] == 'P' && file[2] == 'D' && file[3] == 'F') {
            return false;
        }
        for (byte b : file) {
            if (b == 0) {
                return false;
            }
        }
        return true;
    }
}
