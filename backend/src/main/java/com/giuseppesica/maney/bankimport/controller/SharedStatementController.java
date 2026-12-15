package com.giuseppesica.maney.bankimport.controller;

import com.giuseppesica.maney.bankimport.dto.SharedStatementResponse;
import com.giuseppesica.maney.bankimport.service.SharedStatementService;
import com.giuseppesica.maney.bankimport.service.UploadKeyService;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.UnauthorizedException;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** The inbox of statements sent from a phone (docs/phase-5-bank-import.md). */
@RestController
@RequestMapping("/shared-statements")
public class SharedStatementController {

    private static final MediaType PLAIN_TEXT = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

    private final SharedStatementService statements;
    private final UploadKeyService keys;
    private final AuthenticationHelper auth;

    public SharedStatementController(
            SharedStatementService statements, UploadKeyService keys, AuthenticationHelper auth) {
        this.statements = statements;
        this.keys = keys;
        this.auth = auth;
    }

    /**
     * Called by the iPhone Shortcut, not by the app: the user comes from the upload key, never from a session (so there
     * is no CSRF check, see SecurityConfig). Body: the file, whatever its content type. The answer is a sentence in the
     * phone's language, errors included, because the Shortcut shows it as it is.
     */
    @PostMapping
    public ResponseEntity<String> receive(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            HttpServletRequest request,
            Locale locale)
            throws IOException {
        boolean italian = Locale.ITALIAN.getLanguage().equals(locale.getLanguage());
        try {
            Long userId = keys.authenticate(authorization);
            statements.receive(userId, request.getInputStream(), request.getContentLengthLong());
            return answer(
                    HttpStatus.CREATED,
                    italian
                            ? "Estratto conto ricevuto. Apri Maney per importarlo."
                            : "Statement received. Open Maney to import it.");
        } catch (UnauthorizedException e) {
            return answer(
                    HttpStatus.UNAUTHORIZED,
                    italian
                            ? "La chiave non è valida. Creane una nuova nelle impostazioni di Maney."
                            : "The key is not valid. Create a new one in Maney's settings.");
        } catch (BadRequestException e) {
            return answer(HttpStatus.BAD_REQUEST, refusal(e.getCode(), italian));
        }
    }

    @GetMapping
    public List<SharedStatementResponse> waiting(Authentication authentication) {
        return statements.waiting(auth.currentUserId(authentication));
    }

    /** The file as it was sent. */
    @GetMapping("/{id}/content")
    public ResponseEntity<byte[]> content(Authentication authentication, @PathVariable Long id) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .body(statements.content(auth.currentUserId(authentication), id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        statements.delete(auth.currentUserId(authentication), id);
    }

    private static String refusal(ErrorCode code, boolean italian) {
        return switch (code) {
            case CSV_EMPTY -> italian ? "Il file è vuoto." : "The file is empty.";
            case CSV_TOO_LARGE -> italian ? "Il file supera i 5 MB." : "The file is over 5 MB.";
            case CSV_INVALID ->
                italian
                        ? "Questo non è un file CSV. Nell'app della banca scegli il formato CSV o Excel/CSV."
                        : "This is not a CSV file. Choose the CSV or Excel/CSV format in your bank's app.";
            default -> italian ? "Non è stato possibile leggere il file." : "The file could not be read.";
        };
    }

    private static ResponseEntity<String> answer(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(PLAIN_TEXT).body(message);
    }
}
