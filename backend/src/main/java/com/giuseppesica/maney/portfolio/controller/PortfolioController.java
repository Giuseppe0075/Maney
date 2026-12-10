package com.giuseppesica.maney.portfolio.controller;

import com.giuseppesica.maney.illiquidasset.dto.IlliquidAssetDto;
import com.giuseppesica.maney.illiquidasset.service.IlliquidAssetService;
import com.giuseppesica.maney.portfolio.dto.PortfolioDto;
import com.giuseppesica.maney.security.AuthenticationHelper;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/user/portfolio")
public class PortfolioController {

    private final IlliquidAssetService illiquidAssetService;
    private final AuthenticationHelper authenticationHelper;

    public PortfolioController(IlliquidAssetService illiquidAssetService, AuthenticationHelper authenticationHelper) {
        this.illiquidAssetService = illiquidAssetService;
        this.authenticationHelper = authenticationHelper;
    }

    /** Illiquid assets for now; accounts and balances live under /accounts. */
    @GetMapping
    public ResponseEntity<PortfolioDto> getPortfolio(Authentication authentication) {
        Long portfolioId = authenticationHelper.getAuthenticatedUserPortfolioId(authentication);
        List<IlliquidAssetDto> illiquidAssets = illiquidAssetService.getIlliquidAssets(portfolioId);
        return ResponseEntity.ok(new PortfolioDto(portfolioId, illiquidAssets));
    }
}
