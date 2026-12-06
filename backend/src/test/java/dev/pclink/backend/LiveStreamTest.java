package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.DataInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 0.9.6: one long stream pushes video and AAC sound to the phone as they arrive, and says why it ended. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=live-stream-test")
@ActiveProfiles("test")
class LiveStreamTest extends CommandTestSupport {
    record Rec(int type, byte[] body) {
    }

    static Rec read(DataInputStream in) throws Exception {
        int len = in.readInt();
        int type = in.readUnsignedByte();
        byte[] body = new byte[len - 1];
        in.readFully(body);
        return new Rec(type, body);
    }

    static Rec next(DataInputStream in, int type) throws Exception {
        for (int i = 0; i < 20; i++) {
            Rec r = read(in);
            if (r.type() == type) {
                return r;
            }
            assertThat(r.type()).as("only keepalives in between").isEqualTo(3);
        }
        throw new AssertionError("no record of type " + type);
    }

    static byte[] adts(int frames) {
        byte[] f = {(byte) 0xFF, (byte) 0xF1, 0x50, (byte) 0x80, 0x01, 0x3F, (byte) 0xFC, 1, 2}; // one 9-byte frame
        byte[] out = new byte[f.length * frames];
        for (int i = 0; i < frames; i++) {
            System.arraycopy(f, 0, out, i * f.length, f.length);
        }
        return out;
    }

    @Test
    void videoAndAacArePushedAndTheEndIsTold() throws Exception {
        String user = login("stream-owner@example.com");
        String intruder = login("stream-intruder@example.com");
        Paired pc = pair(user);
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions", List.of("MONITOR", "REMOTE_CONTROL"),
                "unattendedAccess", false), user);
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");

        Map<String, Object> req = new HashMap<>(Map.of("deviceId", pc.deviceId(), "kind", "DESKTOP", "connectionMethod", "RELAY"));
        req.put("video", List.of("H264"));
        req.put("audio", List.of("AAC", "PCM16", "OPUS"));
        String sid = call("POST", "/sessions", req, user).body().get("id").asString();
        assertThat(agentL.next("session.request").get("payload").get("audio").toString()).isEqualTo("[\"AAC\",\"PCM16\"]");

        assertThat(bytes("GET", "/sessions/" + sid + "/stream", null, null, intruder).statusCode()).isEqualTo(404);
        HttpRequest get = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sessions/" + sid + "/stream"))
                .header("Authorization", "Bearer " + user).GET().build();
        HttpResponse<InputStream> resp = http.send(get, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(resp.statusCode()).isEqualTo(200);
        DataInputStream in = new DataInputStream(resp.body());

        agentWs.sendText(envelope("session.accept", Map.of("sessionId", sid, "video", "H264", "audio", "AAC")), true).join();
        assertThat(new String(next(in, 5).body(), StandardCharsets.UTF_8)).isEqualTo("H264,AAC");

        String bin = "application/octet-stream";
        byte[] unit = {0, 0, 0, 1, 0x65, 1, 2, 3};
        assertThat(bytes("PUT", "/agent/sessions/" + sid + "/video?key=true&width=1280&height=720", unit, bin,
                pc.deviceToken()).statusCode()).isEqualTo(204);
        Rec v = next(in, 1);
        java.nio.ByteBuffer vb = java.nio.ByteBuffer.wrap(v.body());
        assertThat(vb.getInt()).isEqualTo(1);
        assertThat(vb.get()).isEqualTo((byte) 1);
        assertThat(vb.getShort()).isEqualTo((short) 1280);
        assertThat(vb.getShort()).isEqualTo((short) 720);
        assertThat(v.body().length).isEqualTo(9 + unit.length);

        String up = "/agent/sessions/" + sid + "/audio?rate=48000&channels=2";
        assertThat(bytes("PUT", up + "&codec=AAC", new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, bin, pc.deviceToken()).statusCode())
                .as("not ADTS").isEqualTo(400);
        assertThat(bytes("PUT", up, new byte[40], bin, pc.deviceToken()).statusCode()).as("PCM on an AAC session").isEqualTo(409);
        assertThat(bytes("PUT", up + "&codec=AAC", adts(3), bin, pc.deviceToken()).statusCode()).isEqualTo(204);
        Rec a = next(in, 2);
        java.nio.ByteBuffer ab = java.nio.ByteBuffer.wrap(a.body());
        assertThat(ab.getInt()).isEqualTo(1);
        assertThat(ab.get()).as("AAC").isEqualTo((byte) 1);
        assertThat(ab.getInt()).isEqualTo(48000);
        assertThat(ab.get()).isEqualTo((byte) 2);
        assertThat(a.body().length).isEqualTo(10 + 27);
        // The polled PCM path is not for AAC sessions.
        assertThat(bytes("GET", "/sessions/" + sid + "/audio?after=0", null, null, user).statusCode()).isEqualTo(409);

        call("DELETE", "/sessions/" + sid, null, user);
        assertThat(new String(next(in, 4).body(), StandardCharsets.UTF_8)).isEqualTo("USER_ENDED");
        assertThat(in.read()).isEqualTo(-1);
        assertThat(bytes("GET", "/sessions/" + sid + "/stream", null, null, user).statusCode()).isEqualTo(410);
        agentWs.abort();
    }
}
