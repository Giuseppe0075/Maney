package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The text of an uploaded statement: read capped at 5 MB, decoded (UTF-8, else Windows-1252), BOM stripped and
 * double-encoded UTF-8 repaired, before any format looks at it.
 */
public final class StatementText {

    public static final int MAX_BYTES = 5 * 1024 * 1024;

    static final String BOM = "﻿";

    /**
     * The lead bytes of UTF-8 read as ISO-8859-1 or Windows-1252 and encoded again: {@code Ã} (à, è...), {@code Â}
     * (no-break space, °...) and {@code â} (€, ’...). Whether the text really is double-encoded is decided by
     * decoding it back.
     */
    private static final Pattern DOUBLE_ENCODED = Pattern.compile("[ÃÂâ]");

    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    private StatementText() {}

    /**
     * The uploaded file ({@link #readBytes}) as text: {@link #decode(byte[])}, the BOM stripped and
     * {@link #repair(String)}.
     *
     * @param declaredLength the request's Content-Length, or -1 if unknown
     */
    public static String read(InputStream in, long declaredLength) {
        return repair(stripBom(decode(readBytes(in, declaredLength))));
    }

    /**
     * Reads the uploaded file without ever holding more than 5 MB + 1 byte: a declared length over 5 MB is refused
     * before reading.
     *
     * @throws BadRequestException if the file is empty or larger than 5 MB
     */
    static byte[] readBytes(InputStream in, long declaredLength) {
        if (declaredLength > MAX_BYTES) {
            throw tooLarge();
        }
        byte[] content;
        try {
            content = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException e) {
            throw new BadRequestException(ErrorCode.CSV_UNREADABLE, "The file could not be read");
        }
        requireSize(content);
        return content;
    }

    /**
     * The file's text: UTF-8 when it is valid UTF-8, otherwise Windows-1252 (what older Italian bank exports use).
     *
     * @throws BadRequestException if the file is empty or larger than 5 MB
     */
    public static String decode(byte[] content) {
        requireSize(content);
        try {
            return strictUtf8().decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            return new String(content, WINDOWS_1252);
        }
    }

    private static void requireSize(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BadRequestException(ErrorCode.CSV_EMPTY, "The file is empty");
        }
        if (content.length > MAX_BYTES) {
            throw tooLarge();
        }
    }

    static String stripBom(String text) {
        return text.startsWith(BOM) ? text.substring(1) : text;
    }

    /**
     * Repairs UTF-8 that was decoded as ISO-8859-1 (or Windows-1252) and encoded again, as Revolut's report is:
     * {@code â‚¬} back to €, {@code Ã } back to à. Only when the text shows such sequences and its characters, taken
     * back as single bytes, are valid UTF-8; otherwise (correct UTF-8, plain ASCII) the text is returned as it is.
     */
    public static String repair(String text) {
        if (!DOUBLE_ENCODED.matcher(text).find()) {
            return text;
        }
        byte[] bytes = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            int b = singleByte(text.charAt(i));
            if (b < 0) {
                return text;
            }
            bytes[i] = (byte) b;
        }
        try {
            String repaired = strictUtf8().decode(ByteBuffer.wrap(bytes)).toString();
            return repaired.indexOf('�') >= 0 ? text : repaired;
        } catch (CharacterCodingException e) {
            return text;
        }
    }

    /** The byte the character was read from: itself up to U+00FF (ISO-8859-1), else its Windows-1252 byte, else -1. */
    private static int singleByte(char c) {
        if (c <= 0xFF) {
            return c;
        }
        ByteBuffer encoded;
        try {
            encoded = WINDOWS_1252
                    .newEncoder()
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(new char[] {c}));
        } catch (CharacterCodingException e) {
            return -1;
        }
        return encoded.remaining() == 1 ? encoded.get() & 0xFF : -1;
    }

    private static CharsetDecoder strictUtf8() {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
    }

    private static BadRequestException tooLarge() {
        return new BadRequestException(
                ErrorCode.CSV_TOO_LARGE, "The file is too large (at most 5 MB)", Map.of("maxBytes", MAX_BYTES));
    }
}
