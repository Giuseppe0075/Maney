package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The built-in formats and how an upload picks one (docs/statement-adapters.md, "Detection"). */
final class StatementAdapters {

    /** Tried in this order by automatic detection. */
    static final List<StatementAdapter> BUILT_IN =
            List.of(new RevolutCsvAdapter(), new RevolutReportAdapter(), new TradeRepublicCsvAdapter());

    private StatementAdapters() {}

    /** The first built-in format that recognises the text. */
    static Optional<StatementAdapter> detect(String text) {
        return BUILT_IN.stream().filter(a -> a.recognizes(text)).findFirst();
    }

    /**
     * The adapter of a built-in format, which must recognise the text.
     *
     * @throws BadRequestException {@code STATEMENT_FORMAT_MISMATCH} (naming the format the text looks like, if any)
     *     when it does not, or {@code CSV_EMPTY}/{@code CSV_INVALID} when the text is not a CSV at all
     */
    static StatementAdapter forPreset(BankPreset preset, String text) {
        StatementAdapter adapter = BUILT_IN.stream()
                .filter(a -> a.format() == preset)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Not a built-in format: " + preset));
        if (adapter.recognizes(text)) {
            return adapter;
        }
        requireCsv(text);
        Optional<StatementAdapter> detected = detect(text);
        Map<String, Object> properties = new HashMap<>();
        properties.put("format", preset.name());
        detected.ifPresent(d -> properties.put("detectedFormat", d.format().name()));
        throw new BadRequestException(
                ErrorCode.STATEMENT_FORMAT_MISMATCH,
                "This file is not " + label(preset)
                        + detected.map(d -> ": it looks like " + label(d.format()))
                                .orElse("")
                        + ". Choose the right format or a saved column mapping",
                properties);
    }

    /**
     * The first built-in format that recognises the text.
     *
     * @throws BadRequestException {@code STATEMENT_FORMAT_UNKNOWN} when none does, or {@code CSV_EMPTY}/{@code
     *     CSV_INVALID} when the text is not a CSV at all
     */
    static StatementAdapter detectOrFail(String text) {
        return detect(text).orElseGet(() -> {
            requireCsv(text);
            throw new BadRequestException(
                    ErrorCode.STATEMENT_FORMAT_UNKNOWN,
                    "Maney doesn't recognise this file: choose a saved column mapping");
        });
    }

    static StatementAdapter generic(MappingSettings settings) {
        return new GenericCsvAdapter(settings);
    }

    private static void requireCsv(String text) {
        BankCsvParser.records(text, ',');
    }

    private static String label(BankPreset format) {
        return switch (format) {
            case REVOLUT -> "a Revolut CSV export";
            case REVOLUT_REPORT -> "a Revolut report";
            case TRADE_REPUBLIC -> "a Trade Republic export";
            case GENERIC, AUTO -> "a column-mapped CSV";
        };
    }
}
