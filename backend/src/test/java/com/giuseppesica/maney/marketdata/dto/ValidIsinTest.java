package com.giuseppesica.maney.marketdata.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValidIsinTest {

    private final ValidIsin.Validator validator = new ValidIsin.Validator();

    @ParameterizedTest
    @ValueSource(
            strings = {"IE00B4L5Y983", "US0378331005", "IE00BK5BQT80", "GB0002634946", "LU0290358497", " ie00b4l5y983 "
            })
    void acceptsRealIsins(String isin) {
        assertThat(validator.isValid(isin, null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "IE00B4L5Y984", // wrong check digit
                "US0378331006", // wrong check digit
                "IE00B4L5Y98", // too short
                "IE00B4L5Y9830", // too long
                "1E00B4L5Y983", // country code must be letters
                "IE00B4L5Y98X", // check digit must be a digit
                "IE00-4L5Y983",
                ""
            })
    void rejectsInvalidIsins(String isin) {
        assertThat(validator.isValid(isin, null)).isFalse();
    }
}
