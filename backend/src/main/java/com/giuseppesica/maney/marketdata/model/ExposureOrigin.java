package com.giuseppesica.maney.marketdata.model;

/** Where one dimension of an instrument's weights comes from (docs/exposure-sources.md, "Gaps"). */
public enum ExposureOrigin {
    /** The linked page. */
    PAGE,
    /** justETF, filling a dimension the linked page does not publish. */
    JUSTETF,
    /** Typed by hand. */
    TYPED
}
