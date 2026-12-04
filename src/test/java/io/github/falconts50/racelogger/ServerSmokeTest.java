package io.github.falconts50.racelogger;

import io.github.falconts50.racelogger.domain.Simulator;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"race-logger.open-browser=false", "race-logger.auto-record.enabled=false"})
class ServerSmokeTest {
    @Autowired Environment environment;
    @Autowired List<TelemetrySourceFactory> simulators;

    @Test
    void defaultLauncherRegistersBothGamesWithExplicitLiveStatusFirst() {
        assertThat(simulators).extracting(TelemetrySourceFactory::simulator)
                .containsExactly(Simulator.EVO, Simulator.RALLY);
    }

    @Test
    void servesDashboardAndStatusAndRejectsUnguardedMutation() throws Exception {
        String base = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port");
        try (HttpClient client = HttpClient.newHttpClient()) {
            var ui = client.send(HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(ui.statusCode()).isEqualTo(200);
            assertThat(ui.body()).contains("<title>race-logger-urn</title>", "Automatic recording");
            assertThat(ui.headers().firstValue("X-Frame-Options")).contains("DENY");
            var script = client.send(HttpRequest.newBuilder(URI.create(base + "/dashboard.js")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(script.statusCode()).isEqualTo(200);
            assertThat(script.body()).contains("/api/application/presence", "pagehide", "pageshow");
            var status = client.send(HttpRequest.newBuilder(URI.create(base + "/api/status")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(status.statusCode()).isEqualTo(200);
            assertThat(status.body()).contains("IDLE", "\"simulator\":\"\"", "captureSupported", "autoRecording", "\"enabled\":false");
            var measurement = client.send(HttpRequest.newBuilder(URI.create(base + "/api/measurement")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(measurement.statusCode()).isEqualTo(200);
            assertThat(measurement.body()).contains("\"processId\":" + ProcessHandle.current().pid(),
                    "\"probeEnabled\":false", "\"compactEnabled\":true");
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
            var application = client.send(HttpRequest.newBuilder(URI.create(base + "/api/application")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(application.body()).contains("\"desktopMode\":false", "\"debugControls\":false");
            for (String action : new String[]{"start", "stop"}) {
                var manual = client.send(HttpRequest.newBuilder(URI.create(base + "/api/recording/" + action))
                        .header("X-Race-Logger", "1").POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(manual.statusCode()).isEqualTo(404);
            }
            var shutdownBlocked = client.send(HttpRequest.newBuilder(URI.create(base + "/api/application/shutdown"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(shutdownBlocked.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void recordingLibraryRequiresGuardedLocalFolderRequests() throws Exception {
        String base = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port");
        try (HttpClient client = HttpClient.newHttpClient()) {
            var history = client.send(HttpRequest.newBuilder(URI.create(base + "/api/library/sessions")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(history.statusCode()).isEqualTo(200);
            assertThat(history.body()).contains("\"recordings\":", "\"warnings\":");
            var address = URI.create(base + "/api/library/folders");
            var blocked = client.send(HttpRequest.newBuilder(address).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"path\":\"relative\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(blocked.statusCode()).isEqualTo(403);
            var invalid = client.send(HttpRequest.newBuilder(address).header("X-Race-Logger", "1")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"path\":\"relative\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(invalid.statusCode()).isEqualTo(400);
            var unknown = client.send(HttpRequest.newBuilder(URI.create(base
                            + "/api/library/unknown/sessions/00000000-0000-0000-0000-000000000001/export")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(unknown.statusCode()).isEqualTo(404);
        }
    }

    @Test
    void tracksRealBrowserConnectionsAndRejectsCrossOriginWebSockets() throws Exception {
        String port = environment.getRequiredProperty("local.server.port");
        String base = "http://127.0.0.1:" + port;
        var address = URI.create("ws://127.0.0.1:" + port + "/api/application/presence");
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThatThrownBy(() -> client.newWebSocketBuilder().header("Origin", "https://example.invalid")
                    .buildAsync(address, new WebSocket.Listener() {}).get(3, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class).cause().isInstanceOf(WebSocketHandshakeException.class)
                    .satisfies(failure -> assertThat(((WebSocketHandshakeException) failure).getResponse().statusCode()).isEqualTo(403));
            var registered = new CompletableFuture<String>();
            WebSocket socket = client.newWebSocketBuilder().header("Origin", base)
                    .buildAsync(address, new WebSocket.Listener() {
                        private final StringBuilder message = new StringBuilder();
                        @Override public void onOpen(WebSocket webSocket) { webSocket.request(Long.MAX_VALUE); }
                        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            message.append(data);
                            if (last) registered.complete(message.toString());
                            return CompletableFuture.completedFuture(null);
                        }
                        @Override public void onError(WebSocket webSocket, Throwable error) {
                            registered.completeExceptionally(error);
                        }
                    }).get(3, TimeUnit.SECONDS);
            try {
                // HTTP upgrade can complete before the server's connection callback registers the page.
                // Its initial status message is sent after registration, so use that protocol event.
                assertThat(registered.get(3, TimeUnit.SECONDS)).contains("\"openPages\":1", "\"shuttingDown\":false");
                var application = client.send(HttpRequest.newBuilder(URI.create(base + "/api/application")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(application.body()).contains("\"openPages\":1", "\"shuttingDown\":false");
            } finally {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "test complete").get(3, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void acceptsExplicitUnicodeLabelsAndRejectsInvalidOrUnguardedUpdates() throws Exception {
        String base = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port");
        try (HttpClient client = HttpClient.newHttpClient()) {
            var address = URI.create(base + "/api/recording/labels");
            var blocked = client.send(HttpRequest.newBuilder(address).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"track\":\"Test\",\"car\":\"Car\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(blocked.statusCode()).isEqualTo(403);
            var updated = client.send(HttpRequest.newBuilder(address).header("X-Race-Logger", "1")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"track\":\"  Турини / СУ 1  \",\"car\":\"Test car\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(updated.statusCode()).isEqualTo(200);
            assertThat(updated.body()).contains("Турини / СУ 1", "Test car");
            var invalid = client.send(HttpRequest.newBuilder(address).header("X-Race-Logger", "1")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"track\":\"bad\\nlabel\",\"car\":\"\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(invalid.statusCode()).isEqualTo(400);
            var labels = client.send(HttpRequest.newBuilder(address).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(labels.body()).isEqualTo(updated.body());
            var history = client.send(HttpRequest.newBuilder(URI.create(base + "/api/sessions/details")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(history.statusCode()).isEqualTo(200);
        }
    }
}
