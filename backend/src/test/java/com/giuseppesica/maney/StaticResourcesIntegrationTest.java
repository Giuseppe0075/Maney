package com.giuseppesica.maney;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Static files through the real servlet container: content types come from its MIME mappings, which MockMvc's mock
 * servlet context does not have.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfiguration.class)
class StaticResourcesIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void theWebManifestHasItsRegisteredContentType() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/manifest.webmanifest"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type"))
                    .hasValueSatisfying(type -> assertThat(type).startsWith("application/manifest+json"));
            assertThat(response.body()).contains("\"display\":\"standalone\"");
        }
    }
}
