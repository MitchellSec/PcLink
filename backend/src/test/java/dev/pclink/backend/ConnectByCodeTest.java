package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pclink.backend.common.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/**
 * Personal server: the phone connects with only the code shown on the PC (PROTOCOL.md "Connect by code").
 * {@code spring.application.name} only forces a context (and database) of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"pclink.auth.registration=first-user-only", "spring.application.name=connect-by-code-test"})
@ActiveProfiles("test")
class ConnectByCodeTest {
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

    String deviceToken(KeyPair kp, String deviceId) throws Exception {
        String challenge = call("POST", "/devices/auth/challenge", Map.of("deviceId", deviceId), null)
                .body().get("challenge").asString();
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(kp.getPrivate());
        s.update(("pclink-device-auth:v1:" + deviceId + ":" + challenge).getBytes(StandardCharsets.UTF_8));
        Resp tok = call("POST", "/devices/auth/token", Map.of("deviceId", deviceId, "challenge", challenge,
                "signature", Base64.getEncoder().encodeToString(s.sign())), null);
        assertThat(tok.status()).isEqualTo(200);
        return tok.body().get("accessToken").asString();
    }

    static Map<String, String> phone(String code, String name) {
        return Map.of("code", code, "deviceName", name, "platform", "android", "locale", "pt-BR");
    }

    @Test
    void phoneConnectsWithOnlyTheCodeFromThePc() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        Resp created = call("POST", "/pairing/codes", Map.of("publicKey",
                Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()), "deviceInfo",
                Map.of("hostname", "NOTEBOOK", "osVersion", "Windows 11", "agentVersion", "0.1.0")), null);
        String code = created.body().get("code").asString();
        String fingerprint = created.body().get("fingerprint").asString();

        // Unknown code: invalid, no session.
        Resp wrong = call("POST", "/connect/preview", Map.of("code", "AAAAAAAA"), null);
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.body().get("code").asString()).isEqualTo("PAIRING_CODE_INVALID");

        // Not paired yet: preview shows the PC and its fingerprint (dashes and case are ignored).
        Resp preview = call("POST", "/connect/preview",
                Map.of("code", code.substring(0, 4).toLowerCase() + "-" + code.substring(4)), null);
        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.body().get("hostname").asString()).isEqualTo("NOTEBOOK");
        assertThat(preview.body().get("fingerprint").asString()).isEqualTo(fingerprint);
        assertThat(preview.body().get("paired").asBoolean()).isFalse();

        // Confirm: owner account created, PC paired, phone signed in.
        Resp first = call("POST", "/connect/confirm", phone(code, "Pixel"), null);
        assertThat(first.status()).isEqualTo(200);
        String phoneToken = first.body().get("accessToken").asString();
        String ownerId = first.body().get("user").get("id").asString();
        Resp devices = call("GET", "/devices", null, phoneToken);
        assertThat(devices.body()).hasSize(1);
        assertThat(devices.body().get(0).get("name").asString()).isEqualTo("NOTEBOOK");
        String deviceId = devices.body().get(0).get("id").asString();

        // The pairing code is single use.
        assertThat(call("POST", "/connect/confirm", phone(code, "Other"), null).status()).isEqualTo(400);
        // The server now has its owner: nobody can register.
        assertThat(call("POST", "/auth/register", Map.of("email", "x@pclink.test", "password",
                "correct horse battery 9", "displayName", "X", "locale", "en"), null).status()).isEqualTo(403);

        // Paired PC: the agent asks for a link code; a phone token cannot.
        String device = deviceToken(kp, deviceId);
        assertThat(call("POST", "/agent/link-code", null, phoneToken).status()).isEqualTo(403);
        Resp link = call("POST", "/agent/link-code", null, device);
        assertThat(link.status()).isEqualTo(201);
        String linkCode = link.body().get("code").asString();
        assertThat(linkCode).matches("^[A-HJKMNP-Z2-9]{8}$");

        Resp linkPreview = call("POST", "/connect/preview", Map.of("code", linkCode), null);
        assertThat(linkPreview.body().get("paired").asBoolean()).isTrue();
        assertThat(linkPreview.body().get("fingerprint").asString()).isEqualTo(fingerprint);

        // A second phone signs in as the same owner and sees the same PC; the link code is single use.
        Resp second = call("POST", "/connect/confirm", phone(linkCode, "Tablet"), null);
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body().get("user").get("id").asString()).isEqualTo(ownerId);
        assertThat(call("GET", "/devices", null, second.body().get("accessToken").asString()).body()).hasSize(1);
        assertThat(call("POST", "/connect/confirm", phone(linkCode, "Again"), null).status()).isEqualTo(400);

        // A new link code replaces the previous one.
        String c1 = call("POST", "/agent/link-code", null, device).body().get("code").asString();
        String c2 = call("POST", "/agent/link-code", null, device).body().get("code").asString();
        assertThat(call("POST", "/connect/preview", Map.of("code", c1), null).status()).isEqualTo(400);
        assertThat(call("POST", "/connect/preview", Map.of("code", c2), null).status()).isEqualTo(200);

        // The PC sees which of its owner's phones are signed in (device token only; no ids or IPs).
        assertThat(call("GET", "/agent/owner-sessions", null, phoneToken).status()).isEqualTo(403);
        Resp owners = call("GET", "/agent/owner-sessions", null, device);
        assertThat(owners.status()).isEqualTo(200);
        var names = new java.util.ArrayList<String>();
        owners.body().get("sessions").forEach(s -> {
            names.add(s.get("deviceName").asString());
            assertThat(s.get("platform").asString()).isEqualToIgnoringCase("android");
            assertThat(s.get("online").asBoolean()).isFalse();
            assertThat(s.has("ipAddress")).isFalse();
        });
        assertThat(names).containsExactlyInAnyOrder("Pixel", "Tablet");
    }
}
