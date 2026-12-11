package com.giuseppesica.maney.marketdata.controller;

import com.giuseppesica.maney.marketdata.dto.ExposureRequest;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.InstrumentRequest;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.service.ExposureService;
import com.giuseppesica.maney.marketdata.service.InstrumentCandidate;
import com.giuseppesica.maney.marketdata.service.InstrumentService;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.marketdata.service.MarketDataService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * The instrument catalog: global reference data, so it is the same for every user. Login is required (SecurityConfig
 * protects all of {@code /api/**}); there is no per-user scoping.
 */
@RestController
@RequestMapping("/instruments")
public class InstrumentController {

    private final InstrumentService instrumentService;
    private final MarketDataService marketDataService;
    private final MarketDataRefresher refresher;
    private final ExposureService exposureService;

    public InstrumentController(
            InstrumentService instrumentService,
            MarketDataService marketDataService,
            MarketDataRefresher refresher,
            ExposureService exposureService) {
        this.instrumentService = instrumentService;
        this.marketDataService = marketDataService;
        this.refresher = refresher;
        this.exposureService = exposureService;
    }

    /** Also starts a background quote refresh if quotes are stale (the response does not wait for it). */
    @GetMapping
    public List<InstrumentResponse> list() {
        refresher.refreshIfStale();
        return instrumentService.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InstrumentResponse create(@Valid @RequestBody InstrumentRequest request) {
        return instrumentService.create(request);
    }

    @PutMapping("/{id}")
    public InstrumentResponse update(@PathVariable Long id, @Valid @RequestBody InstrumentRequest request) {
        return instrumentService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        instrumentService.delete(id);
    }

    /** Provider search by ISIN or name, to pick a symbol; 503 if the provider is unreachable. */
    @GetMapping("/lookup")
    public List<InstrumentCandidate> lookup(@RequestParam String q) {
        return marketDataService.lookup(q);
    }

    /** Fetches the quote now (no transaction is open during the call); 503 if the provider gives none. */
    @PostMapping("/{id}/refresh")
    public InstrumentResponse refresh(@PathVariable Long id) {
        marketDataService.refreshQuote(id);
        return instrumentService.get(id);
    }

    /** Country and sector weights, heaviest first; empty lists when none were typed. */
    @GetMapping("/{id}/exposure")
    public ExposureResponse exposure(@PathVariable Long id) {
        return exposureService.get(id);
    }

    /** Replaces both lists of weights. */
    @PutMapping("/{id}/exposure")
    public ExposureResponse replaceExposure(@PathVariable Long id, @Valid @RequestBody ExposureRequest request) {
        return exposureService.replace(id, request);
    }
}
