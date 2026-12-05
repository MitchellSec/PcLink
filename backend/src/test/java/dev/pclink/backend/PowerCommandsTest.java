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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** Power commands end to end: permission, params schema, nonce, routing to the agent, updates back to the app. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PowerCommandsTest {
    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    record Resp(int status, JsonNode body) {
    }

    Resp call(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(Json.write(body)));
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body().isEmpty() ? null : Json.parse(r.body()));
    }

    String login(String email) throws Exception {
        call("POST", "/auth/register", Map.of("email", email, "password", "correct horse battery 9",
                "displayName", "Tester", "locale", "pt-BR"), null);
        return call("POST", "/auth/login", Map.of("email", email, "password", "correct horse battery 9",
                "deviceName", "Pixel", "platform", "android"), null).body().get("accessToken").asString();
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

    static Map<String, Object> cmd(String type, Map<String, Object> params) {
        return Map.of("type", type, "params", params, "nonce", UUID.randomUUID().toString().replace("-", ""));
    }

    @Test
    void powerCommandsAreCheckedRoutedAndReported() throws Exception {
        String user = login("power-owner@example.com");
        String intruder = login("power-intruder@example.com");

        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        Resp code = call("POST", "/pairing/codes", Map.of("publicKey",
                Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()), "deviceInfo",
                Map.of("hostname", "DESKTOP-P", "osVersion", "Windows 11", "agentVersion", "0.1.0")), null);
        String deviceId = call("POST", "/pairing/confirm", Map.of("code", code.body().get("code").asString(),
                "name", "PC", "permissions", List.of("MONITOR"), "unattendedAccess", false), user)
                .body().get("id").asString();
        String challenge = call("POST", "/devices/auth/challenge", Map.of("deviceId", deviceId), null)
                .body().get("challenge").asString();
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(kp.getPrivate());
        s.update(("pclink-device-auth:v1:" + deviceId + ":" + challenge).getBytes(StandardCharsets.UTF_8));
        String device = call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", challenge,
                "signature", Base64.getEncoder().encodeToString(s.sign())), null).body().get("accessToken").asString();
        String commands = "/devices/" + deviceId + "/commands";

        // Offline PC: nothing is queued.
        call("PUT", "/devices/" + deviceId + "/permissions", Map.of("permissions", List.of("MONITOR", "POWER"),
                "unattendedAccess", false), user);
        Resp offline = call("POST", commands, cmd("POWER_LOCK", Map.of()), user);
        assertThat(offline.status()).isEqualTo(409);
        assertThat(offline.body().get("code").asString()).isEqualTo("DEVICE_OFFLINE");
        call("PUT", "/devices/" + deviceId + "/permissions", Map.of("permissions", List.of("MONITOR"),
                "unattendedAccess", false), user);

        // On connect the agent gets the owner's permission snapshot.
        Listener agentL = new Listener();
        WebSocket agentWs = connect(device, agentL);
        JsonNode snapshot = agentL.next("device.permissions").get("payload");
        assertThat(snapshot.get("permissions").toString()).isEqualTo("[\"MONITOR\"]");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");

        // Without POWER the command is refused before reaching the PC.
        Resp denied = call("POST", commands, cmd("POWER_LOCK", Map.of()), user);
        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.body().get("code").asString()).isEqualTo("PERMISSION_DENIED");

        assertThat(call("PUT", "/devices/" + deviceId + "/permissions", Map.of("permissions",
                List.of("MONITOR", "POWER"), "unattendedAccess", false), user).status()).isEqualTo(200);
        assertThat(agentL.next("device.permissions").get("payload").get("permissions").toString()).contains("POWER");

        // Strict schema: unknown or not-yet-supported types, unknown params and out-of-range delays.
        assertThat(call("POST", commands, cmd("RUN_SCRIPT", Map.of()), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("WAKE_ON_LAN", Map.of()), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("POWER_LOCK", Map.of("x", 1)), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("POWER_SHUTDOWN", Map.of("delaySeconds", 601)), user).status())
                .isEqualTo(400);
        assertThat(call("POST", commands, Map.of("type", "POWER_LOCK", "params", Map.of(), "nonce", "short"), user)
                .status()).isEqualTo(400);

        // Another user cannot target the PC.
        assertThat(call("POST", commands, cmd("POWER_LOCK", Map.of()), intruder).status()).isEqualTo(404);

        // A valid command reaches the agent with the issuing user; the nonce is single use.
        String nonce = UUID.randomUUID().toString().replace("-", "");
        Resp created = call("POST", commands, Map.of("type", "POWER_RESTART", "params", Map.of("delaySeconds", 30),
                "nonce", nonce), user);
        assertThat(created.status()).isEqualTo(202);
        assertThat(created.body().get("status").asString()).isEqualTo("PENDING");
        String commandId = created.body().get("id").asString();
        JsonNode exec = agentL.next("command.execute").get("payload");
        assertThat(exec.get("id").asString()).isEqualTo(commandId);
        assertThat(exec.get("type").asString()).isEqualTo("POWER_RESTART");
        assertThat(exec.get("params").get("delaySeconds").asInt()).isEqualTo(30);
        assertThat(exec.get("userId").asString()).isNotBlank();
        Resp replay = call("POST", commands, Map.of("type", "POWER_RESTART", "params", Map.of(), "nonce", nonce), user);
        assertThat(replay.status()).isEqualTo(409);
        assertThat(replay.body().get("code").asString()).isEqualTo("REPLAY_DETECTED");

        // A phone cannot report command progress; the agent can, and the app hears about it.
        userWs.sendText(envelope("command.update", Map.of("commandId", commandId, "status", "SUCCEEDED")), true).get();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("FORBIDDEN");
        agentWs.sendText(envelope("command.update", Map.of("commandId", commandId, "status", "RUNNING")), true).get();
        assertThat(userL.next("command.update").get("payload").get("status").asString()).isEqualTo("RUNNING");
        agentWs.sendText(envelope("command.update", Map.of("commandId", commandId, "status", "SUCCEEDED",
                "result", Map.of())), true).get();
        assertThat(userL.next("command.update").get("payload").get("status").asString()).isEqualTo("SUCCEEDED");
        Resp done = call("GET", commands + "/" + commandId, null, user);
        assertThat(done.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(done.body().get("completedAt").isNull()).isFalse();
        assertThat(call("GET", commands + "/" + commandId, null, intruder).status()).isEqualTo(404);

        // A finished command stays finished.
        agentWs.sendText(envelope("command.update", Map.of("commandId", commandId, "status", "FAILED")), true).get();
        assertThat(call("POST", commands + "/" + commandId + "/cancel", null, user).body().get("status").asString())
                .isEqualTo("SUCCEEDED");

        // A command the PC has not started can be cancelled.
        String pending = call("POST", commands, cmd("POWER_LOCK", Map.of()), user).body().get("id").asString();
        assertThat(call("POST", commands + "/" + pending + "/cancel", null, user).body().get("status").asString())
                .isEqualTo("CANCELLED");

        userWs.abort();
        agentWs.abort();
    }
}
