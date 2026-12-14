package com.giuseppesica.maney.bankimport.controller;

import com.giuseppesica.maney.bankimport.dto.BankImportResponse;
import com.giuseppesica.maney.bankimport.dto.BankImportSummary;
import com.giuseppesica.maney.bankimport.dto.RowReviewRequest;
import com.giuseppesica.maney.bankimport.dto.SuggestResponse;
import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.service.BankImportService;
import com.giuseppesica.maney.bankimport.service.JevSuggestionService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/bank-imports")
public class BankImportController {

    private final BankImportService importService;
    private final JevSuggestionService jevSuggestions;
    private final AuthenticationHelper auth;

    public BankImportController(
            BankImportService importService, JevSuggestionService jevSuggestions, AuthenticationHelper auth) {
        this.importService = importService;
        this.jevSuggestions = jevSuggestions;
        this.auth = auth;
    }

    /**
     * Body: the bank's statement (at most 5 MB and 20,000 rows), read with a saved mapping ({@code mappingId}), a
     * built-in format ({@code preset}), or the format detected when neither is given or {@code preset=AUTO}
     * (docs/statement-adapters.md). Returns the import in review with its rows; nothing reaches the ledger until the
     * commit.
     */
    @PostMapping(consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_OCTET_STREAM_VALUE})
    @ResponseStatus(HttpStatus.CREATED)
    public BankImportResponse upload(
            Authentication authentication,
            @RequestParam Long accountId,
            @RequestParam(required = false) Long mappingId,
            @RequestParam(required = false) BankPreset preset,
            @RequestParam(required = false) String fileName,
            HttpServletRequest request)
            throws IOException {
        // Read from the stream, never buffered whole: over 5 MB is refused by Content-Length or after 5 MB + 1 byte.
        return importService.upload(
                auth.currentUserId(authentication),
                accountId,
                mappingId,
                preset,
                fileName,
                request.getInputStream(),
                request.getContentLengthLong());
    }

    @GetMapping
    public List<BankImportSummary> list(Authentication authentication) {
        return importService.list(auth.currentUserId(authentication));
    }

    @GetMapping("/{id}")
    public BankImportResponse get(Authentication authentication, @PathVariable Long id) {
        return importService.get(auth.currentUserId(authentication), id);
    }

    @PatchMapping("/{id}/rows")
    public BankImportResponse review(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody RowReviewRequest request) {
        return importService.review(auth.currentUserId(authentication), id, request);
    }

    /** Asks Jev for a category for the pending expense and income rows no rule matched (docs/jev-suggestions.md). */
    @PostMapping("/{id}/suggest")
    public SuggestResponse suggest(Authentication authentication, @PathVariable Long id) {
        return jevSuggestions.suggest(auth.currentUserId(authentication), id);
    }

    @PostMapping("/{id}/commit")
    public BankImportResponse commit(Authentication authentication, @PathVariable Long id) {
        return importService.commit(auth.currentUserId(authentication), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(Authentication authentication, @PathVariable Long id) {
        importService.discard(auth.currentUserId(authentication), id);
    }
}
