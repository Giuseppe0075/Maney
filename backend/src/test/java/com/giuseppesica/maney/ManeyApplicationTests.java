package com.giuseppesica.maney;

import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Starts the whole application against real Postgres: Flyway migrations run and Hibernate validates them. */
@SpringBootTest
@Import(PostgresTestcontainersConfiguration.class)
class ManeyApplicationTests {

    @Test
    void contextLoads() {
    }
}
