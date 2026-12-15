package com.giuseppesica.maney.marketdata.controller;

import com.giuseppesica.maney.marketdata.dto.ExposureRequest;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceRequest;
import com.giuseppesica.maney.marketdata.dto.HistoryLoadResponse;
import com.giuseppesica.maney.marketdata.dto.InstrumentRequest;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.service.ExposureService;
import com.giuseppesica.maney.marketdata.service.ExposureSourceService;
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
    private final ExposureSourceService exposureSourceService;

    public InstrumentController(
            InstrumentService instrumentService,
            MarketDataService marketDataService,
            MarketDataRefresher refresher,
            ExposureService exposureService,
            ExposureSourceService exposureSourceService) {
        this.instrumentService = instrumentService;
        this.marketDataService = marketDataService;
        this.refresher = refresher;
        this.exposureService = exposureService;
        this.exposureSourceService = exposureSourceService;
    }

    /**
     * Also starts a background quote refresh if quotes are stale, and a background read of fund pages linked 30 days
     * ago or more (the response waits for neither).
     */
    @GetMapping
    public List<InstrumentResponse> list() {
        refresher.refreshIfStale();
        exposureSourceService.refreshStaleInBackground();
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

    /**
     * Loads the instrument's daily price history from justETF now and waits for it: only days with no close get one.
     * Works again on an instrument already loaded. 503 if justETF is unreachable or market data is off, 409 if the
     * configured price provider takes no history from justETF.
     */
    @PostMapping("/{id}/history")
    public HistoryLoadResponse loadHistory(@PathVariable Long id) {
        return marketDataService.loadHistoryNow(id);
    }

    /** Country and sector weights, heaviest first; empty lists when none were typed. */
    @GetMapping("/{id}/exposure")
    public ExposureResponse exposure(@PathVariable Long id) {
        return exposureService.get(id);
    }

    /**
     * Saves the typed lists of weights; while linked, 409 {@code EXPOSURE_LINKED} for a list the fund page publishes.
     */
    @PutMapping("/{id}/exposure")
    public ExposureResponse replaceExposure(@PathVariable Long id, @Valid @RequestBody ExposureRequest request) {
        return exposureService.replace(id, request);
    }

    /** Links the fund's iShares, Vanguard, Invesco or justETF page and reads its weights now (docs/exposure-sources.md). */
    @PutMapping("/{id}/exposure-source")
    public ExposureResponse linkExposureSource(
            @PathVariable Long id, @Valid @RequestBody ExposureSourceRequest request) {
        return exposureSourceService.link(id, request.url());
    }

    /** Unlinks the fund page; the weights stay and become editable. */
    @DeleteMapping("/{id}/exposure-source")
    public ExposureResponse unlinkExposureSource(@PathVariable Long id) {
        return exposureSourceService.unlink(id);
    }

    /** Reads the linked page now; 429 within a minute of the last time, 503 {@code EXPOSURE_FETCH} if it fails. */
    @PostMapping("/{id}/exposure-source/refresh")
    public ExposureResponse refreshExposureSource(@PathVariable Long id) {
        return exposureSourceService.refresh(id);
    }
}
