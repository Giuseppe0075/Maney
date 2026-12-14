package com.giuseppesica.maney.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** IBANs as Maney stores and compares them: upper case without spaces, checked loosely (no checksum). */
public final class Iban {

    /** Country, check digits, 10 to 30 letters or digits. */
    public static final Pattern PATTERN = Pattern.compile("[A-Z]{2}\\d{2}[A-Z0-9]{10,30}");

    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0\\u202F]+");
    private static final Pattern IN_TEXT = Pattern.compile("(?<![A-Z0-9])[A-Z]{2}\\d{2}[A-Z0-9]{10,30}(?![A-Z0-9])");

    private Iban() {}

    /** Upper case without spaces; null when blank. Does not check the shape: see {@link #isValid}. */
    public static String normalize(String iban) {
        if (iban == null) {
            return null;
        }
        String s = WHITESPACE.matcher(iban).replaceAll("").toUpperCase(Locale.ROOT);
        return s.isEmpty() ? null : s;
    }

    public static boolean isValid(String normalized) {
        return normalized != null && PATTERN.matcher(normalized).matches();
    }

    /** The IBANs written (without spaces) in a text, e.g. {@code "Transfer to ACME (IT60X0542811101000000123456)"}. */
    public static List<String> findIn(String text) {
        List<String> found = new ArrayList<>();
        if (text == null) {
            return found;
        }
        Matcher m = IN_TEXT.matcher(text.toUpperCase(Locale.ROOT));
        while (m.find()) {
            found.add(m.group());
        }
        return found;
    }
}
