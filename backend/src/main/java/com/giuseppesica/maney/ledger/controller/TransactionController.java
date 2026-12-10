package com.giuseppesica.maney.ledger.controller;

import com.giuseppesica.maney.ledger.dto.PageResponse;
import com.giuseppesica.maney.ledger.dto.TransactionFilter;
import com.giuseppesica.maney.ledger.dto.TransactionRequest;
import com.giuseppesica.maney.ledger.dto.TransactionResponse;
import com.giuseppesica.maney.ledger.service.TransactionService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/transactions")
public class TransactionController {

    private final TransactionService transactionService;
    private final AuthenticationHelper auth;

    public TransactionController(TransactionService transactionService, AuthenticationHelper auth) {
        this.transactionService = transactionService;
        this.auth = auth;
    }

    /** Filters (all optional): from, to, accountId, categoryId, tag, kind, q. */
    @GetMapping
    public PageResponse<TransactionResponse> list(
            Authentication authentication,
            TransactionFilter filter,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return transactionService.list(auth.currentUserId(authentication), filter, page, size);
    }

    @GetMapping("/{id}")
    public TransactionResponse get(Authentication authentication, @PathVariable Long id) {
        return transactionService.get(auth.currentUserId(authentication), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse create(Authentication authentication, @Valid @RequestBody TransactionRequest request) {
        return transactionService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public TransactionResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody TransactionRequest request) {
        return transactionService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        transactionService.delete(auth.currentUserId(authentication), id);
    }
}
