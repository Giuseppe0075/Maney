package com.giuseppesica.maney.marketdata.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The fund's product page on ishares.com or vanguard.co.uk, as pasted (English pages only). */
public record ExposureSourceRequest(
        @NotBlank @Size(max = ExposureSourceRequest.MAX_URL_LENGTH)
        String url) {

    public static final int MAX_URL_LENGTH = 500;
}
