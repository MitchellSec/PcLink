package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.6.0 view-only live screen: session handshake, frame relay with back-pressure, and every way it ends. */
// Own context: the per-IP sign-up limit (5 per 10 min) is shared by every test in one context.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=live-view-test")
@ActiveProfiles("test")
class LiveViewTest extends CommandTestSupport {
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};

    void allow(String user, Paired pc, String... perms) throws Exception {
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions", List.of(perms),
                "unattendedAccess", false), user);
    }

    Map<String, Object> req(Paired pc) {
        return Map.of("deviceId", pc.deviceId(), "kind", "DESKTOP", "connectionMethod", "RELAY", "monitorIndex", 1);
    }

    @Test
    void phoneSeesFramesFromThePcUntilItEnds() throws Exception {
        String user = login("live-owner@example.com");
        String intruder = login("live-intruder@example.com");
        Paired pc = pair(user);
        allow(user, pc, "MONITOR");

        // Offline, then no permission, then unsupported modes.
        allow(user, pc, "REMOTE_CONTROL");
        assertThat(call("POST", "/sessions", req(pc), user).body().get("code").asString()).isEqualTo("DEVICE_OFFLINE");
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        allow(user, pc, "MONITOR");
        assertThat(call("POST", "/sessions", req(pc), user).status()).isEqualTo(403);
        allow(user, pc, "MONITOR", "REMOTE_CONTROL");
        agentL.next("device.permissions");
        assertThat(call("POST", "/sessions", Map.of("deviceId", pc.deviceId(), "connectionMethod", "WEBRTC"), user)
                .status()).isEqualTo(400);
        assertThat(call("POST", "/sessions", req(pc), intruder).status()).isEqualTo(404);

        Resp created = call("POST", "/sessions", req(pc), user);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().get("state").asString()).isEqualTo("REQUESTED");
        String sid = created.body().get("id").asString();
        JsonNode request = agentL.next("session.request").get("payload");
        assertThat(request.get("sessionId").asString()).isEqualTo(sid);
        assertThat(request.get("monitorIndex").asInt()).isEqualTo(1);
        assertThat(call("GET", "/sessions", null, user).body().size()).isEqualTo(1);

        String upload = "/agent/sessions/" + sid + "/frame?width=1280&height=720";
        // Not accepted yet: no frames.
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode()).isEqualTo(410);
        agentWs.sendText(envelope("session.accept", Map.of("sessionId", sid)), true).join();
        Thread.sleep(200);

        Paired other = pair(user);
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", other.deviceToken()).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, "nope".getBytes(), "image/jpeg", pc.deviceToken()).statusCode()).isEqualTo(400);

        // The upload waits for the phone (back-pressure); the phone gets the newest frame with its size.
        CompletableFuture<Integer> put = CompletableFuture.supplyAsync(() -> {
            try {
                return bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        HttpResponse<byte[]> frame = bytes("GET", "/sessions/" + sid + "/frame?after=0", null, null, user);
        assertThat(frame.statusCode()).isEqualTo(200);
        assertThat(frame.body()).isEqualTo(JPEG);
        assertThat(frame.headers().firstValue("X-Frame-Seq")).contains("1");
        assertThat(frame.headers().firstValue("X-Frame-Width")).contains("1280");
        assertThat(put.get()).isEqualTo(204);
        assertThat(bytes("GET", "/sessions/" + sid + "/frame?after=0", null, null, intruder).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/sessions", null, user).body().get(0).get("state").asString()).isEqualTo("ACTIVE");

        // One frame in flight (0.8.0): frame 2 is taken at once because the phone already has frame 1; frame 3 then
        // waits until the phone fetched frame 2 — and the phone gets the newest one, 3.
        long t0 = System.currentTimeMillis();
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode()).isEqualTo(204);
        assertThat(System.currentTimeMillis() - t0).isLessThan(2000);
        CompletableFuture<Integer> third = CompletableFuture.supplyAsync(() -> {
            try {
                return bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(400);
        assertThat(third).isNotDone();
        HttpResponse<byte[]> newest = bytes("GET", "/sessions/" + sid + "/frame?after=1", null, null, user);
        assertThat(newest.headers().firstValue("X-Frame-Seq")).contains("3");
        assertThat(third.get()).isEqualTo(204);

        // The phone ends it: the PC is told and further frames are refused.
        assertThat(call("DELETE", "/sessions/" + sid, null, user).status()).isEqualTo(204);
        assertThat(agentL.next("session.ended").get("payload").get("reason").asString()).isEqualTo("USER_ENDED");
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode()).isEqualTo(410);
        HttpResponse<byte[]> gone = bytes("GET", "/sessions/" + sid + "/frame?after=1", null, null, user);
        assertThat(gone.statusCode()).isEqualTo(410);
        assertThat(new String(gone.body())).contains("SESSION_ENDED");

        // The PC can refuse, and can stop a session itself.
        String s2 = call("POST", "/sessions", req(pc), user).body().get("id").asString();
        agentL.next("session.request");
        agentWs.sendText(envelope("session.reject", Map.of("sessionId", s2, "reason", "PERMISSION_DENIED")), true).join();
        Thread.sleep(200);
        HttpResponse<byte[]> rejected = bytes("GET", "/sessions/" + s2 + "/frame", null, null, user);
        assertThat(rejected.statusCode()).isEqualTo(410);
        assertThat(new String(rejected.body())).contains("PERMISSION_DENIED");

        String s3 = call("POST", "/sessions", req(pc), user).body().get("id").asString();
        agentL.next("session.request");
        agentWs.sendText(envelope("session.accept", Map.of("sessionId", s3)), true).join();
        agentWs.sendText(envelope("session.end", Map.of("sessionId", s3)), true).join();
        Thread.sleep(200);
        assertThat(new String(bytes("GET", "/sessions/" + s3 + "/frame", null, null, user).body())).contains("PC_ENDED");

        // A new session replaces the open one; pausing on the PC ends it.
        String s4 = call("POST", "/sessions", req(pc), user).body().get("id").asString();
        agentL.next("session.request");
        call("POST", "/sessions", req(pc), user);
        assertThat(agentL.next("session.ended").get("payload").get("reason").asString()).isEqualTo("REPLACED");
        assertThat(new String(bytes("GET", "/sessions/" + s4 + "/frame", null, null, user).body())).contains("REPLACED");
        agentWs.sendText(envelope("device.state", Map.of("paused", true)), true).join();
        assertThat(agentL.next("session.ended").get("payload").get("reason").asString()).isEqualTo("DEVICE_PAUSED");
        assertThat(call("POST", "/sessions", req(pc), user).body().get("code").asString()).isEqualTo("DEVICE_PAUSED");
        assertThat(call("GET", "/sessions", null, user).body().size()).isZero();
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }

    @Test
    void phoneInputIsRelayedOnlyForItsOpenSession() throws Exception {
        String user = login("control-owner@example.com");
        String intruder = login("control-intruder@example.com");
        Paired pc = pair(user);
        allow(user, pc, "MONITOR", "REMOTE_CONTROL");
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");
        Listener badL = new Listener();
        WebSocket badWs = connect(intruder, badL);
        badL.next("hello");

        String sid = call("POST", "/sessions", req(pc), user).body().get("id").asString();
        agentL.next("session.request");
        Map<String, Object> click = Map.of("sessionId", sid, "t", "mouse.click", "x", 0.5, "y", 0.25, "button", "left");
        // Not accepted yet.
        userWs.sendText(envelope("session.input", click), true).join();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("SESSION_ENDED");

        agentWs.sendText(envelope("session.accept", Map.of("sessionId", sid)), true).join();
        userL.next("session.accepted");
        userWs.sendText(envelope("session.input", click), true).join();
        JsonNode relayed = agentL.next("session.input");
        assertThat(relayed.get("sessionId").asString()).isEqualTo(sid);
        assertThat(relayed.get("payload").get("t").asString()).isEqualTo("mouse.click");
        assertThat(relayed.get("payload").get("x").asDouble()).isEqualTo(0.5);

        // Quality (0.8.0) is relayed the same way; unknown values are refused.
        userWs.sendText(envelope("session.quality", Map.of("sessionId", sid, "quality", "SHARP")), true).join();
        assertThat(agentL.next("session.quality").get("payload").get("quality").asString()).isEqualTo("SHARP");
        userWs.sendText(envelope("session.quality", Map.of("sessionId", sid, "quality", "ULTRA")), true).join();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("VALIDATION_FAILED");
        badWs.sendText(envelope("session.quality", Map.of("sessionId", sid, "quality", "FAST")), true).join();
        assertThat(badL.next("error").get("payload").get("code").asString()).isEqualTo("FORBIDDEN");

        // Someone else, or the PC itself, cannot drive it.
        badWs.sendText(envelope("session.input", click), true).join();
        assertThat(badL.next("error").get("payload").get("code").asString()).isEqualTo("FORBIDDEN");
        agentWs.sendText(envelope("session.input", click), true).join();
        assertThat(agentL.next("error").get("payload").get("code").asString()).isEqualTo("VALIDATION_FAILED");

        call("DELETE", "/sessions/" + sid, null, user);
        userWs.sendText(envelope("session.input", click), true).join();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("SESSION_ENDED");
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
        userWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
        badWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }
}
