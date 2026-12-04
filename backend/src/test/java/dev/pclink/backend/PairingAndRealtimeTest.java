package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pclink.backend.common.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** End-to-end Stage 2 flow over real HTTP and WebSocket against an in-memory H2 database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PairingAndRealtimeTest {
    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    record Resp(int status, JsonNode body) {
    }

    Resp call(String method, String path, Object body, String bearer, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(Json.write(body)));
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        headers.forEach(b::header);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body().isEmpty() ? null : Json.parse(r.body()));
    }

    Resp call(String method, String path, Object body, String bearer) throws Exception {
        return call(method, path, body, bearer, Map.of());
    }

    String login(String email) throws Exception {
        assertThat(call("POST", "/auth/register", Map.of("email", email, "password", "correct horse battery 9",
                "displayName", "Tester", "locale", "pt-BR"), null).status()).isEqualTo(201);
        Resp r = call("POST", "/auth/login", Map.of("email", email, "password", "correct horse battery 9",
                "deviceName", "Pixel", "platform", "android"), null);
        assertThat(r.status()).isEqualTo(200);
        return r.body().get("accessToken").asString();
    }

    static String sign(KeyPair kp, String deviceId, String challenge) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(kp.getPrivate());
        s.update(("pclink-device-auth:v1:" + deviceId + ":" + challenge).getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(s.sign());
    }

    String deviceToken(KeyPair kp, String deviceId) throws Exception {
        Resp ch = call("POST", "/devices/auth/challenge", Map.of("deviceId", deviceId), null);
        assertThat(ch.status()).isEqualTo(200);
        String challenge = ch.body().get("challenge").asString();
        Resp tok = call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", challenge,
                "signature", sign(kp, deviceId, challenge)), null);
        assertThat(tok.status()).isEqualTo(200);
        // A challenge is single use.
        Resp again = call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", challenge,
                "signature", sign(kp, deviceId, challenge)), null);
        assertThat(again.status()).isEqualTo(401);
        return tok.body().get("accessToken").asString();
    }

    static final class Listener implements WebSocket.Listener {
        final LinkedBlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
        private final StringBuilder buf = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                inbox.add(Json.parse(buf.toString()));
                buf.setLength(0);
            }
            ws.request(1);
            return null;
        }

        JsonNode next(String type) throws InterruptedException {
            while (true) {
                JsonNode n = inbox.poll(5, TimeUnit.SECONDS);
                assertThat(n).as("waiting for " + type).isNotNull();
                if (type.equals(n.get("type").asString())) {
                    return n;
                }
            }
        }
    }

    WebSocket connect(String bearer, Listener l) throws Exception {
        String ticket = call("POST", "/ws/ticket", null, bearer).body().get("ticket").asString();
        return http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?ticket=" + ticket), l).get(5, TimeUnit.SECONDS);
    }

    static String envelope(String type, Object payload) {
        return Json.write(Map.of("v", 1, "id", UUID.randomUUID().toString(), "type", type,
                "ts", Instant.now().toString(), "payload", payload));
    }

    @Test
    void pairAuthenticateStreamTelemetryAndRevoke() throws Exception {
        String user = login("owner@example.com");
        String intruder = login("intruder@example.com");

        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        String spki = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        Resp code = call("POST", "/pairing/codes", Map.of("publicKey", spki, "deviceInfo",
                Map.of("hostname", "DESKTOP-1", "osVersion", "Windows 11", "agentVersion", "0.1.0")), null);
        assertThat(code.status()).isEqualTo(201);
        String pairingId = code.body().get("pairingId").asString();
        String pollSecret = code.body().get("pollSecret").asString();
        String pairingCode = code.body().get("code").asString();
        assertThat(pairingCode).matches("^[A-HJKMNP-Z2-9]{8}$");
        assertThat(code.body().get("fingerprint").asString()).matches("^([0-9A-F]{4}-){7}[0-9A-F]{4}$");

        assertThat(call("GET", "/pairing/codes/" + pairingId + "/status", null, null,
                Map.of("X-Pairing-Secret", "wrong")).status()).isEqualTo(404);
        assertThat(call("GET", "/pairing/codes/" + pairingId + "/status", null, null,
                Map.of("X-Pairing-Secret", pollSecret)).body().get("status").asString()).isEqualTo("PENDING");

        Resp preview = call("POST", "/pairing/preview", Map.of("code", pairingCode.substring(0, 4) + "-"
                + pairingCode.substring(4).toLowerCase()), user);
        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.body().get("hostname").asString()).isEqualTo("DESKTOP-1");

        assertThat(call("POST", "/pairing/confirm", Map.of("code", "ZZZZZZZZ", "name", "x",
                "permissions", java.util.List.of()), user).body().get("code").asString())
                .isEqualTo("PAIRING_CODE_INVALID");

        Resp confirm = call("POST", "/pairing/confirm", Map.of("code", pairingCode, "name", "Meu PC",
                "permissions", java.util.List.of("MONITOR"), "unattendedAccess", false), user);
        assertThat(confirm.status()).isEqualTo(201);
        String deviceId = confirm.body().get("id").asString();
        assertThat(confirm.body().get("permissions").get(0).asString()).isEqualTo("MONITOR");

        // Single use: confirming again fails.
        assertThat(call("POST", "/pairing/confirm", Map.of("code", pairingCode, "name", "again",
                "permissions", java.util.List.of()), user).status()).isEqualTo(400);

        Resp status = call("GET", "/pairing/codes/" + pairingId + "/status", null, null,
                Map.of("X-Pairing-Secret", pollSecret));
        assertThat(status.body().get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(status.body().get("deviceId").asString()).isEqualTo(deviceId);

        // A forged signature (other key) is refused.
        KeyPair other = g.generateKeyPair();
        String ch = call("POST", "/devices/auth/challenge", Map.of("deviceId", deviceId), null)
                .body().get("challenge").asString();
        assertThat(call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", ch,
                "signature", sign(other, deviceId, ch)), null).status()).isEqualTo(401);

        String device = deviceToken(kp, deviceId);

        // Owner scoping: another user sees nothing and cannot touch the device.
        assertThat(call("GET", "/devices", null, user).body().size()).isEqualTo(1);
        assertThat(call("GET", "/devices", null, intruder).body().size()).isZero();
        assertThat(call("GET", "/devices/" + deviceId, null, intruder).status()).isEqualTo(404);
        assertThat(call("DELETE", "/devices/" + deviceId, null, intruder).status()).isEqualTo(404);
        // A device token cannot call user endpoints.
        assertThat(call("GET", "/devices", null, device).status()).isEqualTo(403);
        assertThat(call("PUT", "/devices/" + deviceId + "/permissions", Map.of("permissions",
                java.util.List.of("MONITOR", "POWER"), "unattendedAccess", true), user).status()).isEqualTo(200);
        JsonNode updated = call("GET", "/devices/" + deviceId, null, user).body();
        assertThat(updated.get("unattendedAccess").asBoolean()).isTrue();
        assertThat(updated.get("permissions").size()).isEqualTo(2);

        // Realtime: device connects, owner subscribes, telemetry flows, device id cannot be spoofed.
        Listener agentL = new Listener();
        WebSocket agentWs = connect(device, agentL);
        assertThat(agentL.next("hello").get("payload").get("principal").asString()).isEqualTo("device");

        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");
        Listener intruderL = new Listener();
        WebSocket intruderWs = connect(intruder, intruderL);
        intruderL.next("hello");

        intruderWs.sendText(envelope("telemetry.subscribe", Map.of("deviceId", deviceId)), true).get();
        assertThat(intruderL.next("error").get("payload").get("code").asString()).isEqualTo("PERMISSION_DENIED");

        userWs.sendText(envelope("telemetry.subscribe", Map.of("deviceId", deviceId)), true).get();
        assertThat(agentL.next("telemetry.subscribe").get("payload").get("deviceId").asString()).isEqualTo(deviceId);

        agentWs.sendText(envelope("telemetry.sample", Map.of("deviceId", UUID.randomUUID().toString(),
                "cpu", Map.of("usagePercent", 12.5))), true).get();
        JsonNode sample = userL.next("telemetry.sample");
        assertThat(sample.get("payload").get("deviceId").asString()).isEqualTo(deviceId);
        assertThat(sample.get("payload").get("cpu").get("usagePercent").asDouble()).isEqualTo(12.5);

        // Replay guard: the same envelope id twice is rejected.
        String dup = envelope("telemetry.unsubscribe", Map.of("deviceId", deviceId));
        userWs.sendText(dup, true).get();
        userWs.sendText(dup, true).get();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("REPLAY_DETECTED");

        // A ticket is single use.
        String ticket = call("POST", "/ws/ticket", null, user).body().get("ticket").asString();
        http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws?ticket=" + ticket),
                new Listener()).get(5, TimeUnit.SECONDS);
        CompletableFuture<WebSocket> reuse = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?ticket=" + ticket), new Listener());
        assertThat(reuse).failsWithin(5, TimeUnit.SECONDS);

        // Removing the device revokes it immediately: agent is told and its token stops working.
        assertThat(call("DELETE", "/devices/" + deviceId, null, user).status()).isEqualTo(204);
        agentL.next("device.revoked");
        assertThat(call("POST", "/ws/ticket", null, device).status()).isEqualTo(401);
        assertThat(call("GET", "/devices", null, user).body().size()).isZero();

        userWs.abort();
        intruderWs.abort();
        agentWs.abort();
    }

    @Test
    void meProfileAndSessions() throws Exception {
        // Open (multi-user) server: connect-by-code is disabled.
        Resp connect = call("POST", "/connect/preview", Map.of("code", "AAAAAAAA"), null);
        assertThat(connect.status()).isEqualTo(403);
        String token = login("me@example.com");
        assertThat(call("GET", "/me", null, token).body().get("email").asString()).isEqualTo("me@example.com");
        assertThat(call("PATCH", "/me", Map.of("displayName", "Novo"), token).body().get("displayName").asString())
                .isEqualTo("Novo");
        Resp sessions = call("GET", "/me/sessions", null, token);
        assertThat(sessions.body().size()).isEqualTo(1);
        assertThat(sessions.body().get(0).get("current").asBoolean()).isTrue();
        assertThat(call("POST", "/me/password", Map.of("currentPassword", "wrong", "newPassword",
                "another strong pass 7"), token).status()).isEqualTo(400);
        String sid = sessions.body().get(0).get("id").asString();
        assertThat(call("DELETE", "/me/sessions/" + sid, null, token).status()).isEqualTo(204);
        assertThat(call("GET", "/me", null, token).status()).isEqualTo(401);
    }
}
