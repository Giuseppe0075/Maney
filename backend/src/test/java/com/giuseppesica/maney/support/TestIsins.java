package com.giuseppesica.maney.support;

import java.util.concurrent.atomic.AtomicLong;

/** Fresh ISINs with a valid check digit, so tests never share instruments (prices are global per instrument). */
public final class TestIsins {

    private static final AtomicLong NEXT = new AtomicLong(System.nanoTime() % 100_000_000L + 300_000_000L);

    private TestIsins() {}

    public static String next() {
        String body = "XS%09d".formatted(NEXT.incrementAndGet() % 1_000_000_000L);
        StringBuilder digits = new StringBuilder();
        for (char c : body.toCharArray()) {
            digits.append(Character.digit(c, 36));
        }
        int sum = 0;
        boolean doubleIt = true;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (doubleIt) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            doubleIt = !doubleIt;
        }
        return body + (10 - sum % 10) % 10;
    }
}
