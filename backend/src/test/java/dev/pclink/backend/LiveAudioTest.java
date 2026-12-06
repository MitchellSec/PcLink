package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 0.9.1 PC sound over a RELAY live screen session. */
// Own context: the per-IP sign-up limit (5 per 10 min) is shared by every test in one context.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=live-audio-test")
@ActiveProfiles("test")
class LiveAudioTest extends CommandTestSupport {
    void allow(String user, Paired pc, String... perms) throws Exception {
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions", List.of(perms),
                "unattendedAccess", false), user);
    }

    Map<String, Object> req(Paired pc) {
        return Map.of("deviceId", pc.deviceId(), "kind", "DESKTOP", "connectionMethod", "RELAY", "monitorIndex", 1);
    }

    /** Audio records: [length][seq][rate][channels][pcm] → seq list, checking the header. */
    static List<Integer> audioSeqs(byte[] body) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(body);
        List<Integer> out = new java.util.ArrayList<>();
        while (b.hasRemaining()) {
            int len = b.getInt();
            out.add(b.getInt());
            assertThat(b.getInt()).isEqualTo(48000);
            assertThat(b.get()).isEqualTo((byte) 2);
            b.position(b.position() + len - 9);
        }
        return out;
    }

    @Test
    void pcSoundReachesThePhoneWithoutWaitingAndOnlyTheNewestWhenBehind() throws Exception {
        String user = login("audio-owner@example.com");
        Paired pc = pair(user);
        allow(user, pc, "MONITOR", "REMOTE_CONTROL");
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");

        Map<String, Object> withAudio = new java.util.HashMap<>(req(pc));
        withAudio.put("audio", List.of("PCM16"));
        String sid = call("POST", "/sessions", withAudio, user).body().get("id").asString();
        assertThat(agentL.next("session.request").get("payload").get("audio").get(0).asString()).isEqualTo("PCM16");
        agentWs.sendText(envelope("session.accept", Map.of("sessionId", sid, "audio", "PCM16")), true).join();
        assertThat(userL.next("session.accepted").get("payload").get("audio").asString()).isEqualTo("PCM16");

        String up = "/agent/sessions/" + sid + "/audio?rate=48000&channels=2";
        String bin = "application/octet-stream";
        byte[] tenMs = new byte[48 * 2 * 2 * 10]; // 10 ms of 48 kHz stereo
        assertThat(bytes("PUT", up, new byte[3], bin, pc.deviceToken()).statusCode()).isEqualTo(400);
        assertThat(bytes("PUT", "/agent/sessions/" + sid + "/audio?rate=48000&channels=6", tenMs, bin, pc.deviceToken())
                .statusCode()).isEqualTo(400);
        // Never waits for the phone: 50 chunks (500 ms) go through at once.
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < 50; i++) {
            assertThat(bytes("PUT", up, tenMs, bin, pc.deviceToken()).statusCode()).isEqualTo(204);
        }
        assertThat(System.currentTimeMillis() - t0).isLessThan(5000);
        // A new phone gets only the newest ~250 ms; then exactly what follows.
        HttpResponse<byte[]> first = bytes("GET", "/sessions/" + sid + "/audio?after=0", null, null, user);
        assertThat(audioSeqs(first.body())).hasSize(25).endsWith(50);
        assertThat(first.headers().firstValue("X-Audio-Seq")).contains("50");
        assertThat(bytes("PUT", up, tenMs, bin, pc.deviceToken()).statusCode()).isEqualTo(204);
        assertThat(audioSeqs(bytes("GET", "/sessions/" + sid + "/audio?after=50", null, null, user).body()))
                .containsExactly(51);
        call("DELETE", "/sessions/" + sid, null, user);

        // A PC that answers without audio: the phone is told, and the PC cannot push any.
        String s2 = call("POST", "/sessions", withAudio, user).body().get("id").asString();
        agentL.next("session.request");
        agentWs.sendText(envelope("session.accept", Map.of("sessionId", s2)), true).join();
        userL.next("session.accepted");
        HttpResponse<byte[]> none = bytes("GET", "/sessions/" + s2 + "/audio?after=0", null, null, user);
        assertThat(none.statusCode()).isEqualTo(409);
        assertThat(new String(none.body())).contains("AUDIO_UNAVAILABLE");
        assertThat(bytes("PUT", "/agent/sessions/" + s2 + "/audio?rate=48000&channels=2", tenMs, bin, pc.deviceToken())
                .statusCode()).isEqualTo(409);
        call("DELETE", "/sessions/" + s2, null, user);
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
        userWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }
}
