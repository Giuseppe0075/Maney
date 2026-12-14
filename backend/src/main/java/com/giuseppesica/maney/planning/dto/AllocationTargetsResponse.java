package com.giuseppesica.maney.planning.dto;

import java.math.BigDecimal;
import java.util.List;

/** {@code level} is {@code ASSET_CLASS}, {@code INSTRUMENT}, or null without targets. */
public record AllocationTargetsResponse(String level, List<Target> targets, BigDecimal liquidityTarget) {

    /** {@code instrumentId} and {@code name} are set for instrument keys. */
    public record Target(String key, Long instrumentId, String name, BigDecimal targetPct) {}
}
