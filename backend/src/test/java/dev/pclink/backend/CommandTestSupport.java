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
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/** HTTP/WebSocket helpers shared by the command end-to-end tests. */
abstract class CommandTestSupport {
    @LocalServerPort
    int port;

    final HttpClient http = HttpClient.newHttpClient();

    record Resp(int status, JsonNode body) {
    }

    record Paired(String deviceId, String deviceToken) {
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

    HttpResponse<byte[]> bytes(String method, String path, byte[] body, String contentType, String bearer)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Authorization", "Bearer " + bearer)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            b.header("Content-Type", contentType);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** Like {@link #bytes} but without Content-Length (chunked), so the server has to count the bytes itself. */
    int chunkedStatus(String path, byte[] body, String bearer) throws Exception {
        HttpRequest r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Authorization", "Bearer " + bearer).header("Content-Type", "image/jpeg")
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(body))).build();
        return http.send(r, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    String login(String email) throws Exception {
        call("POST", "/auth/register", Map.of("email", email, "password", "correct horse battery 9",
                "displayName", "Tester", "locale", "pt-BR"), null);
        return call("POST", "/auth/login", Map.of("email", email, "password", "correct horse battery 9",
                "deviceName", "Pixel", "platform", "android"), null).body().get("accessToken").asString();
    }

    /** Pairs a new PC to the user (MONITOR only) and signs the PC in. */
    Paired pair(String user) throws Exception {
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
        String token = call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", challenge,
                "signature", Base64.getEncoder().encodeToString(s.sign())), null).body().get("accessToken").asString();
        return new Paired(deviceId, token);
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
}
