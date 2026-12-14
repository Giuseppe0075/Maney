package com.giuseppesica.maney.importer.controller;

import com.giuseppesica.maney.importer.dto.NetWorthImportReport;
import com.giuseppesica.maney.importer.dto.PriceImportReport;
import com.giuseppesica.maney.importer.service.NetWorthImportService;
import com.giuseppesica.maney.importer.service.PriceImportService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Phase 4 imports: manual price history and the sheet's "Storico Patrimonio" tab. */
@RestController
@RequestMapping("/import")
public class HistoryImportController {

    private final PriceImportService priceImportService;
    private final NetWorthImportService netWorthImportService;
    private final AuthenticationHelper auth;

    public HistoryImportController(
            PriceImportService priceImportService,
            NetWorthImportService netWorthImportService,
            AuthenticationHelper auth) {
        this.priceImportService = priceImportService;
        this.netWorthImportService = netWorthImportService;
        this.auth = auth;
    }

    /**
     * Body: {@code isin,date,close[,currency]} rows. Prices belong to the shared instrument catalog. With
     * {@code dryRun=true} (the default) nothing is saved; {@code overwrite=true} replaces existing manual and sheet
     * closes too.
     */
    @PostMapping(
            path = "/prices",
            consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE})
    public PriceImportReport importPrices(
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean overwrite,
            @RequestBody String csv) {
        return priceImportService.importPrices(csv, dryRun, overwrite);
    }

    /** Body: the "Storico Patrimonio" tab downloaded as CSV. With {@code dryRun=true} (the default) nothing is saved. */
    @PostMapping(
            path = "/sheet/net-worth",
            consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE})
    public NetWorthImportReport importNetWorth(
            Authentication authentication,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestBody String csv) {
        return netWorthImportService.importNetWorth(auth.currentUserId(authentication), csv, dryRun);
    }
}
