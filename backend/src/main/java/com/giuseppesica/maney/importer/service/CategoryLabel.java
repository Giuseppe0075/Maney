package com.giuseppesica.maney.importer.service;

/** A sheet category such as "🎾 Sport": the leading emoji (if any) and the name. */
record CategoryLabel(String emoji, String name) {

    static CategoryLabel parse(String label) {
        String trimmed = label.trim();
        int space = trimmed.indexOf(' ');
        if (space > 0) {
            String first = trimmed.substring(0, space);
            if (first.codePoints().noneMatch(Character::isLetterOrDigit)) {
                return new CategoryLabel(first, trimmed.substring(space + 1).trim());
            }
        }
        return new CategoryLabel(null, trimmed);
    }
}
