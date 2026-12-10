package com.giuseppesica.maney.investments.controller;

import com.giuseppesica.maney.investments.dto.TradeFilter;
import com.giuseppesica.maney.investments.dto.TradeRequest;
import com.giuseppesica.maney.investments.dto.TradeResponse;
import com.giuseppesica.maney.investments.service.TradeService;
import com.giuseppesica.maney.ledger.dto.PageResponse;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/trades")
public class TradeController {

    private final TradeService tradeService;
    private final AuthenticationHelper auth;

    public TradeController(TradeService tradeService, AuthenticationHelper auth) {
        this.tradeService = tradeService;
        this.auth = auth;
    }

    /** Filters (all optional): instrumentId, accountId, from, to. Newest first. */
    @GetMapping
    public PageResponse<TradeResponse> list(
            Authentication authentication,
            TradeFilter filter,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return tradeService.list(auth.currentUserId(authentication), filter, page, size);
    }

    @GetMapping("/{id}")
    public TradeResponse get(Authentication authentication, @PathVariable Long id) {
        return tradeService.get(auth.currentUserId(authentication), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TradeResponse create(Authentication authentication, @Valid @RequestBody TradeRequest request) {
        return tradeService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public TradeResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody TradeRequest request) {
        return tradeService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        tradeService.delete(auth.currentUserId(authentication), id);
    }
}
