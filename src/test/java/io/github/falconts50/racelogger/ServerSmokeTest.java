package io.github.falconts50.racelogger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"race-logger.open-browser=false", "race-logger.auto-record.enabled=false"})
class ServerSmokeTest {
    @Autowired Environment environment;

    @Test
    void servesDashboardAndStatusAndRejectsUnguardedMutation() throws Exception {
        String base = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port");
        try (HttpClient client = HttpClient.newHttpClient()) {
            var ui = client.send(HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(ui.statusCode()).isEqualTo(200);
            assertThat(ui.body()).contains("Race Logger", "Start recording");
            var status = client.send(HttpRequest.newBuilder(URI.create(base + "/api/status")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(status.statusCode()).isEqualTo(200);
            assertThat(status.body()).contains("IDLE", "captureSupported", "autoRecording", "\"enabled\":false");
            var blocked = client.send(HttpRequest.newBuilder(URI.create(base + "/api/recording/start"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(blocked.statusCode()).isEqualTo(403);
            var autoBlocked = client.send(HttpRequest.newBuilder(URI.create(base + "/api/recording/auto/true"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(autoBlocked.statusCode()).isEqualTo(403);
            var autoDisabled = client.send(HttpRequest.newBuilder(URI.create(base + "/api/recording/auto/false"))
                    .header("X-Race-Logger", "1").POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(autoDisabled.statusCode()).isEqualTo(200);
            assertThat(autoDisabled.body()).contains("\"enabled\":false", "DISABLED");
        }
    }
}
