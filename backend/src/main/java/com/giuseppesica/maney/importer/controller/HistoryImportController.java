package com.giuseppesica.maney.importer.controller;

import com.giuseppesica.maney.importer.dto.NetWorthImportReport;
import com.giuseppesica.maney.importer.service.NetWorthImportService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 4 import of the sheet's "Storico Patrimonio" tab. Prices are shared and only the server loads them
 * (docs/shared-instruments.md): there is no price import.
 */
@RestController
@RequestMapping("/import")
public class HistoryImportController {

    private final NetWorthImportService netWorthImportService;
    private final AuthenticationHelper auth;

    public HistoryImportController(NetWorthImportService netWorthImportService, AuthenticationHelper auth) {
        this.netWorthImportService = netWorthImportService;
        this.auth = auth;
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
