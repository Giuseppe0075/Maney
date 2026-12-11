package com.giuseppesica.maney.bankimport.service;

import java.util.Locale;
import java.util.regex.Pattern;

/** Text normalization used to compare bank descriptions with rules, notes and account names. */
public final class Merchant {

    /** A card-terminal suffix such as {@code *1234} or {@code *2K4L5}: an asterisk and a token with a digit. */
    private static final Pattern TERMINAL_SUFFIX = Pattern.compile("\\*\\s*\\S*\\d\\S*");

    private static final Pattern NOT_A_LETTER = Pattern.compile("[^\\p{L}\\s]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private Merchant() {}

    /**
     * Lower-case, card-terminal suffixes removed, digits and punctuation removed, spaces collapsed: {@code
     * "AMZN Mktp IT*2K4L5"} and {@code "Amzn mktp it"} both become {@code "amzn mktp it"}.
     */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = text.toLowerCase(Locale.ROOT);
        s = TERMINAL_SUFFIX.matcher(s).replaceAll(" ");
        s = NOT_A_LETTER.matcher(s).replaceAll(" ");
        return SPACES.matcher(s).replaceAll(" ").trim();
    }

    /** Lower-case with spaces collapsed, digits and punctuation kept. */
    public static String simplify(String text) {
        if (text == null) {
            return "";
        }
        return SPACES.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }

    /** The row text that rules and history are compared with: description and counterparty. */
    static String text(String description, String counterparty) {
        if (counterparty == null || counterparty.isBlank()) {
            return description == null ? "" : description;
        }
        if (description == null || description.isBlank()) {
            return counterparty;
        }
        return description + " " + counterparty;
    }

    /**
     * The merchant a learned rule is about: the counterparty when the file has one, else the description; at most
     * {@value #MAX_KEY} characters (a rule's pattern), cut at a word boundary.
     */
    static String key(String description, String counterparty) {
        String fromCounterparty = normalize(counterparty);
        return truncateAtWord(fromCounterparty.isEmpty() ? normalize(description) : fromCounterparty, MAX_KEY);
    }

    static final int MAX_KEY = 255;

    static String truncateAtWord(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int space = text.lastIndexOf(' ', max);
        return (space > 0 ? text.substring(0, space) : text.substring(0, max)).trim();
    }

    /** Whether {@code needle} appears in {@code haystack} as whole words (both already normalized). */
    static boolean containsWords(String haystack, String needle) {
        return !needle.isEmpty() && (" " + haystack + " ").contains(" " + needle + " ");
    }
}
