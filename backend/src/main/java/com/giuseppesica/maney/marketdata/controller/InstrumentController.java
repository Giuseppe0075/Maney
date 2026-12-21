package com.giuseppesica.maney.marketdata.controller;

import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.InstrumentRequest;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.dto.InstrumentTaxRequest;
import com.giuseppesica.maney.marketdata.dto.TickerMatchResponse;
import com.giuseppesica.maney.marketdata.service.ExposureService;
import com.giuseppesica.maney.marketdata.service.ExposureSourceService;
import com.giuseppesica.maney.marketdata.service.InstrumentService;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * The logged-in user's instruments (docs/shared-instruments.md): shared, server-managed instruments the user has linked,
 * with the user's own tax settings. An instrument not in the user's list answers 404.
 */
@RestController
@RequestMapping("/instruments")
public class InstrumentController {

    private final InstrumentService instrumentService;
    private final MarketDataRefresher refresher;
    private final ExposureService exposureService;
    private final ExposureSourceService exposureSourceService;
    private final AuthenticationHelper auth;

    public InstrumentController(
            InstrumentService instrumentService,
            MarketDataRefresher refresher,
            ExposureService exposureService,
            ExposureSourceService exposureSourceService,
            AuthenticationHelper auth) {
        this.instrumentService = instrumentService;
        this.refresher = refresher;
        this.exposureService = exposureService;
        this.exposureSourceService = exposureSourceService;
        this.auth = auth;
    }

    /**
     * Also starts a background quote refresh if quotes are stale, and a background read of the breakdowns that are due
     * (the response waits for neither).
     */
    @GetMapping
    public List<InstrumentResponse> list(Authentication authentication) {
        refresher.refreshIfStale();
        exposureSourceService.refreshStaleInBackground();
        return instrumentService.list(auth.currentUserId(authentication));
    }

    /** Adds an instrument by ISIN; 409 if already in the list, 404 if unknown, 503 if the sources are unreachable. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InstrumentResponse add(Authentication authentication, @Valid @RequestBody InstrumentRequest request) {
        return instrumentService.add(auth.currentUserId(authentication), request);
    }

    /** The shares and funds with this ticker, to add one by its ISIN; 503 if the search cannot be reached. */
    @GetMapping("/search")
    public List<TickerMatchResponse> search(Authentication authentication, @RequestParam String ticker) {
        return instrumentService.findByTicker(auth.currentUserId(authentication), ticker);
    }

    /** Changes the user's tax rate and treatment of the instrument. */
    @PutMapping("/{id}")
    public InstrumentResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody InstrumentTaxRequest request) {
        return instrumentService.update(auth.currentUserId(authentication), id, request);
    }

    /** Removes it from the user's list; 409 if the user has trades in it. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(Authentication authentication, @PathVariable Long id) {
        instrumentService.remove(auth.currentUserId(authentication), id);
    }

    /** Country and sector weights, heaviest first; empty lists when there are none. */
    @GetMapping("/{id}/exposure")
    public ExposureResponse exposure(Authentication authentication, @PathVariable Long id) {
        return exposureService.get(auth.currentUserId(authentication), id);
    }
}
