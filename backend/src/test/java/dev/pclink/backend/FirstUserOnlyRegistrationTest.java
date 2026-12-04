package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pclink.backend.common.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** Personal server mode: only the first account can be created; the owner can still sign in. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "pclink.auth.registration=first-user-only")
@ActiveProfiles("test")
class FirstUserOnlyRegistrationTest {
    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    record Resp(int status, JsonNode body) {
    }

    Resp post(String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body().isEmpty() ? null : Json.parse(r.body()));
    }

    static Map<String, String> account(String email) {
        return Map.of("email", email, "password", "correct horse battery 9", "displayName", "Owner", "locale", "pt-BR");
    }

    @Test
    void onlyTheFirstAccountIsAccepted() throws Exception {
        assertThat(post("/auth/register", account("owner@pclink.test")).status()).isEqualTo(201);

        Resp second = post("/auth/register", account("stranger@pclink.test"));
        assertThat(second.status()).isEqualTo(403);
        assertThat(second.body().get("code").asString()).isEqualTo("FORBIDDEN");

        Resp login = post("/auth/login", Map.of("email", "owner@pclink.test", "password", "correct horse battery 9",
                "deviceName", "Pixel", "platform", "android"));
        assertThat(login.status()).isEqualTo(200);
        assertThat(post("/auth/login", Map.of("email", "stranger@pclink.test", "password", "correct horse battery 9",
                "deviceName", "Pixel", "platform", "android")).status()).isEqualTo(401);
    }
}
