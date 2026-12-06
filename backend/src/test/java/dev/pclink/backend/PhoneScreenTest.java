package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.11.0: the phone shows its own screen on its PC; frames relay with back-pressure, either side can stop it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=phone-screen-test")
@ActiveProfiles("test")
class PhoneScreenTest extends CommandTestSupport {
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};

    @Test
    void phoneScreenOnThePc() throws Exception {
        String user = login("phone-screen@example.com");
        Paired pc = pair(user);
        String base = "/devices/" + pc.deviceId() + "/phone-screen";

        // The PC must be online.
        assertThat(call("POST", base, Map.of("phoneName", "Pixel"), user).status()).isEqualTo(409);

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        String intruder = login("phone-screen-intruder@example.com");
        assertThat(call("POST", base, Map.of("phoneName", "Pixel"), intruder).status()).isEqualTo(404);
        for (String bad : new String[] {"", "   ", "x".repeat(65), "a\nb"}) {
            assertThat(call("POST", base, Map.of("phoneName", bad), user).status()).as(bad).isEqualTo(400);
        }
        Resp started = call("POST", base, Map.of("phoneName", " Pixel 9 "), user);
        assertThat(started.status()).isEqualTo(201);
        String sid = started.body().get("sessionId").asString();
        JsonNode msg = agentL.next("phone.screen.started").get("payload");
        assertThat(msg.get("sessionId").asString()).isEqualTo(sid);
        assertThat(msg.get("phoneName").asString()).isEqualTo("Pixel 9");

        String upload = base + "/" + sid + "/frame?width=720&height=1600";
        String fetch = "/agent/phone-screen/" + sid + "/frame?after=";
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", intruder).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, "nope".getBytes(), "image/jpeg", user).statusCode()).isEqualTo(400);
        assertThat(bytes("PUT", base + "/" + sid + "/frame?width=5000&height=10", JPEG, "image/jpeg", user).statusCode())
                .isEqualTo(400);
        assertThat(bytes("PUT", upload, new byte[1024 * 1024 + 1], "image/jpeg", user).statusCode()).isEqualTo(413);
        // A phone may not fetch, and another PC cannot see this session.
        assertThat(bytes("GET", fetch + "0", null, null, user).statusCode()).isEqualTo(403);
        Paired other = pair(user);
        assertThat(bytes("GET", fetch + "0", null, null, other.deviceToken()).statusCode()).isEqualTo(404);

        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", user).statusCode()).isEqualTo(204);
        HttpResponse<byte[]> f = bytes("GET", fetch + "0", null, null, pc.deviceToken());
        assertThat(f.statusCode()).isEqualTo(200);
        assertThat(f.body()).isEqualTo(JPEG);
        assertThat(f.headers().firstValue("X-Frame-Seq")).contains("1");
        assertThat(f.headers().firstValue("X-Frame-Width")).contains("720");
        assertThat(f.headers().firstValue("X-Frame-Height")).contains("1600");

        // One frame in flight: frame 2 goes at once, frame 3 waits until the PC took frame 2.
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", user).statusCode()).isEqualTo(204);
        long t0 = System.currentTimeMillis();
        CompletableFuture<Integer> third = CompletableFuture.supplyAsync(() -> {
            try {
                return bytes("PUT", upload, JPEG, "image/jpeg", user).statusCode();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(400);
        assertThat(third).isNotDone();
        HttpResponse<byte[]> f2 = bytes("GET", fetch + "1", null, null, pc.deviceToken());
        assertThat(f2.headers().firstValue("X-Frame-Seq").orElseThrow()).isIn("2", "3");
        assertThat(third.get()).isEqualTo(204);
        assertThat(System.currentTimeMillis() - t0).isLessThan(2_000);

        // The PC stops it: the phone's next upload is refused and the phone hears why.
        Listener phoneL = new Listener();
        WebSocket phoneWs = connect(user, phoneL);
        assertThat(bytes("DELETE", "/agent/phone-screen/" + sid, null, null, other.deviceToken()).statusCode()).isEqualTo(404);
        assertThat(bytes("DELETE", "/agent/phone-screen/" + sid, null, null, pc.deviceToken()).statusCode()).isEqualTo(204);
        JsonNode ended = phoneL.next("phone.screen.ended").get("payload");
        assertThat(ended.get("reason").asString()).isEqualTo("PC_ENDED");
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", user).statusCode()).isEqualTo(410);
        assertThat(agentL.next("phone.screen.ended").get("payload").get("reason").asString()).isEqualTo("PC_ENDED");

        // A new one, stopped by the phone; starting another replaces the old.
        String sid2 = call("POST", base, Map.of("phoneName", "Pixel"), user).body().get("sessionId").asString();
        agentL.next("phone.screen.started");
        String sid3 = call("POST", base, Map.of("phoneName", "Pixel"), user).body().get("sessionId").asString();
        assertThat(agentL.next("phone.screen.ended").get("payload").get("reason").asString()).isEqualTo("REPLACED");
        agentL.next("phone.screen.started");
        assertThat(bytes("PUT", base + "/" + sid2 + "/frame?width=10&height=10", JPEG, "image/jpeg", user).statusCode())
                .isEqualTo(410);
        assertThat(bytes("DELETE", base + "/" + sid3, null, null, intruder).statusCode()).isEqualTo(404);
        assertThat(bytes("DELETE", base + "/" + sid3, null, null, user).statusCode()).isEqualTo(204);
        assertThat(agentL.next("phone.screen.ended").get("payload").get("reason").asString()).isEqualTo("PHONE_ENDED");
        assertThat(bytes("GET", "/agent/phone-screen/" + sid3 + "/frame?after=0", null, null, pc.deviceToken()).statusCode())
                .isEqualTo(410);
        phoneWs.abort();
        agentWs.abort();
    }
}
