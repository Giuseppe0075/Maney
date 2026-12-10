package com.giuseppesica.maney.importer.dto;

import java.math.BigDecimal;

/** Where an instrument stands after the imported trades alone: quantity held and its cost basis in EUR. */
public record PositionPreview(String instrument, BigDecimal quantity, BigDecimal invested) {}
