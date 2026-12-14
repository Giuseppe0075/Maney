package com.giuseppesica.maney.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.user.service.UserDataCleaner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Every cleaner states its order: one without {@code @Order} sorts after the ledger, whose accounts and categories
 * its rows may still point to.
 */
class UserDataCleanerOrderTest {

    @Test
    void everyCleanerHasAnOrder() throws IOException {
        Path sources = Path.of("src/main/java");
        List<Path> cleaners;
        try (Stream<Path> files = Files.walk(sources)) {
            cleaners = files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> read(f).contains("implements UserDataCleaner"))
                    .toList();
        }
        assertThat(cleaners).isNotEmpty();
        assertThat(cleaners)
                .allSatisfy(f -> assertThat(read(f))
                        .as(f.getFileName().toString())
                        .containsAnyOf(
                                "@Order(UserDataCleaner.FEATURE_ORDER)", "@Order(UserDataCleaner.LEDGER_ORDER)"));
        assertThat(UserDataCleaner.FEATURE_ORDER).isLessThan(UserDataCleaner.LEDGER_ORDER);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
