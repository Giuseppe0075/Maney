package com.giuseppesica.maney.importer.controller;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.ImportReport;
import com.giuseppesica.maney.importer.dto.TradeImportReport;
import com.giuseppesica.maney.importer.service.SheetImportService;
import com.giuseppesica.maney.importer.service.TradeImportService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import java.util.List;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/import")
public class SheetImportController {

    private static final int MAX_SKIPPED_CATEGORIES = 200;

    private final SheetImportService importService;
    private final TradeImportService tradeImportService;
    private final AuthenticationHelper auth;

    public SheetImportController(
            SheetImportService importService, TradeImportService tradeImportService, AuthenticationHelper auth) {
        this.importService = importService;
        this.tradeImportService = tradeImportService;
        this.auth = auth;
    }

    /**
     * Body: a CSV of historical movements (docs/historical-csv-import.md). With {@code dryRun=true} (the default) nothing is saved
     * and the report shows what would happen. Each {@code skipCategory} (a label as listed in the report's
     * {@code categories}) leaves its rows out.
     */
    @PostMapping(
            path = "/sheet",
            consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE})
    public ImportReport importSheet(
            Authentication authentication,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestParam(name = "skipCategory", required = false) List<String> skipCategories,
            @RequestBody String csv) {
        if (skipCategories != null && skipCategories.size() > MAX_SKIPPED_CATEGORIES) {
            throw new BadRequestException("At most " + MAX_SKIPPED_CATEGORIES + " categories can be skipped");
        }
        return importService.importMovements(
                auth.currentUserId(authentication),
                csv,
                dryRun,
                skipCategories == null ? Set.of() : Set.copyOf(skipCategories));
    }

    /**
     * Body: the "Log Transazioni" tab downloaded as CSV; trades are paid from (and sells paid into) {@code accountId}, or
     * move no money without it.
     * With {@code dryRun=true} (the default) nothing is saved.
     */
    @PostMapping(
            path = "/sheet/trades",
            consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE})
    public TradeImportReport importTrades(
            Authentication authentication,
            @RequestParam(required = false) Long accountId,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestBody String csv) {
        return tradeImportService.importTrades(auth.currentUserId(authentication), accountId, csv, dryRun);
    }
}
