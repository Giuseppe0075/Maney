package com.giuseppesica.maney.ledger.controller;

import com.giuseppesica.maney.ledger.dto.AccountRequest;
import com.giuseppesica.maney.ledger.dto.AccountResponse;
import com.giuseppesica.maney.ledger.dto.BalanceRequest;
import com.giuseppesica.maney.ledger.service.AccountService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/accounts")
public class AccountController {

    private final AccountService accountService;
    private final AuthenticationHelper auth;

    public AccountController(AccountService accountService, AuthenticationHelper auth) {
        this.accountService = accountService;
        this.auth = auth;
    }

    @GetMapping
    public List<AccountResponse> list(Authentication authentication) {
        return accountService.list(auth.currentUserId(authentication));
    }

    @GetMapping("/{id}")
    public AccountResponse get(Authentication authentication, @PathVariable Long id) {
        return accountService.get(auth.currentUserId(authentication), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse create(Authentication authentication, @Valid @RequestBody AccountRequest request) {
        return accountService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public AccountResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody AccountRequest request) {
        return accountService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        accountService.delete(auth.currentUserId(authentication), id);
    }

    /** Opening balance or reconciliation: adds an adjustment so the balance on that date matches. */
    @PostMapping("/{id}/balance")
    public AccountResponse setBalance(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody BalanceRequest request) {
        return accountService.setBalance(auth.currentUserId(authentication), id, request);
    }
}
