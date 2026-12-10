package com.giuseppesica.maney.portfolio.dto;

import com.giuseppesica.maney.illiquidasset.dto.IlliquidAssetDto;
import java.util.List;

public record PortfolioDto(Long id, List<IlliquidAssetDto> illiquidAssets) {}
