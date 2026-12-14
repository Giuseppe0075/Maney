package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class StatementTextTest {

    @Test
    void readsTheBodyCappedAt5Mb() {
        assertThat(StatementText.read(new ByteArrayInputStream("a,b\n".getBytes(StandardCharsets.UTF_8)), -1))
                .isEqualTo("a,b\n");
        // Refused from the Content-Length alone, before reading anything.
        InputStream unread = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("must not be read");
            }
        };
        assertThatThrownBy(() -> StatementText.read(unread, StatementText.MAX_BYTES + 1L))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
        // No Content-Length (chunked): reading stops after 5 MB + 1 byte.
        InputStream endless = new InputStream() {
            long served;

            @Override
            public int read() {
                if (++served > StatementText.MAX_BYTES + 1L) {
                    throw new AssertionError("read past the cap");
                }
                return 'a';
            }
        };
        assertThatThrownBy(() -> StatementText.read(endless, -1))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
    }

    @Test
    void decodesUtf8OrFallsBackToWindows1252() {
        assertThat(StatementText.decode("Caffè".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("Caffè");
        assertThat(StatementText.decode("Caffè".getBytes(Charset.forName("windows-1252"))))
                .isEqualTo("Caffè");
        assertThatThrownBy(() -> StatementText.decode(new byte[0])).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> StatementText.decode(new byte[StatementText.MAX_BYTES + 1]))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
    }

    @Test
    void stripsTheBomAndRepairsDoubleEncodedUtf8() {
        String original = "Titolarità,\"-79,80€\",Deposito\u00a0 (EUR)";
        // Revolut's report: UTF-8 read as ISO-8859-1 and written again as UTF-8.
        byte[] doubled = new String(original.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)
                .getBytes(StandardCharsets.UTF_8);
        assertThat(new String(doubled, StandardCharsets.UTF_8)).contains("Ã").contains("â\u0082¬");
        assertThat(StatementText.read(new ByteArrayInputStream(doubled), doubled.length))
                .isEqualTo(original);
        byte[] withBom = ("\uFEFF" + original).getBytes(StandardCharsets.UTF_8);
        assertThat(StatementText.read(new ByteArrayInputStream(withBom), -1)).isEqualTo(original);
    }

    @Test
    void repairsWindows1252DoubleEncodingToo() {
        String original = "Caffè 2,50€ – ok";
        String doubled = new String(original.getBytes(StandardCharsets.UTF_8), Charset.forName("windows-1252"));
        assertThat(doubled).contains("â‚¬");
        assertThat(StatementText.repair(doubled)).isEqualTo(original);
    }

    @Test
    void leavesCorrectTextAlone() {
        assertThat(StatementText.repair("Date,Description\n4 Dec 2026,Coffee,-2.50\n"))
                .isEqualTo("Date,Description\n4 Dec 2026,Coffee,-2.50\n");
        assertThat(StatementText.repair("Titolarità,Città,-79,80€,Ãœber")).isEqualTo("Titolarità,Città,-79,80€,Ãœber");
        assertThat(StatementText.repair("Château Â la carte")).isEqualTo("Château Â la carte");
    }
}
