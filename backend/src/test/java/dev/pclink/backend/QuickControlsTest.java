package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.4.0 quick controls: media, processes, monitors and the screenshot image path (memory only, single download). */
// Own context: the per-IP sign-up limit (5 per 10 min) is shared by every test in one context.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=quick-controls-test")
@ActiveProfiles("test")
class QuickControlsTest extends CommandTestSupport {
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};

    @Test
    void quickControlsAreValidatedRoutedAndScreenshotsRelayedOnce() throws Exception {
        String user = login("quick-owner@example.com");
        String intruder = login("quick-intruder@example.com");
        Paired pc = pair(user);
        Paired otherPc = pair(intruder);
        String commands = "/devices/" + pc.deviceId() + "/commands";

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");

        // MONITOR (granted at pairing) is enough for the monitor list; media needs MEDIA.
        assertThat(call("POST", commands, cmd("MONITOR_LIST", Map.of()), user).status()).isEqualTo(202);
        assertThat(agentL.next("command.execute").get("payload").get("type").asString()).isEqualTo("MONITOR_LIST");
        assertThat(call("POST", commands, cmd("MEDIA_KEY", Map.of("key", "PLAY_PAUSE")), user).status()).isEqualTo(403);

        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions",
                List.of("MONITOR", "MEDIA", "SCREENSHOT", "PROCESSES"), "unattendedAccess", false), user);
        agentL.next("device.permissions");

        // Strict params.
        assertThat(call("POST", commands, cmd("MEDIA_KEY", Map.of("key", "EJECT")), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("MEDIA_SET_VOLUME", Map.of("level", 101)), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("PROCESS_KILL", Map.of("pid", 42)), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("PROCESS_KILL", Map.of("pid", 0, "name", "x")), user).status())
                .isEqualTo(400);
        assertThat(call("POST", commands, cmd("SCREENSHOT", Map.of("monitorIndex", 32)), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("PROCESS_LIST", Map.of("all", true)), user).status()).isEqualTo(400);

        // Valid commands reach the agent with normalized params; results come back to the app.
        assertThat(call("POST", commands, cmd("MEDIA_SET_VOLUME", Map.of("level", 35)), user).status())
                .isEqualTo(202);
        assertThat(agentL.next("command.execute").get("payload").get("params").get("level").asInt()).isEqualTo(35);
        Resp kill = call("POST", commands, cmd("PROCESS_KILL", Map.of("pid", 4242, "name", "notepad")), user);
        JsonNode killExec = agentL.next("command.execute").get("payload");
        assertThat(killExec.get("params").get("name").asString()).isEqualTo("notepad");
        agentWs.sendText(envelope("command.update", Map.of("commandId", kill.body().get("id").asString(),
                "status", "SUCCEEDED", "result", Map.of())), true).get();
        assertThat(userL.next("command.update").get("payload").get("status").asString()).isEqualTo("SUCCEEDED");

        // Screenshot: upload by the executing PC only, download once by the owner.
        Resp shot = call("POST", commands, cmd("SCREENSHOT", Map.of("monitorIndex", 0)), user);
        String shotId = shot.body().get("id").asString();
        agentL.next("command.execute");
        String upload = "/agent/commands/" + shotId + "/screenshot";
        String download = commands + "/" + shotId + "/screenshot";
        assertThat(bytes("GET", download, null, null, user).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, "not a jpeg".getBytes(), "image/jpeg", pc.deviceToken()).statusCode())
                .isEqualTo(400);
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", otherPc.deviceToken()).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", user).statusCode()).isEqualTo(403);
        assertThat(chunkedStatus(upload, new byte[4 * 1024 * 1024 + 1], pc.deviceToken()))
                .isEqualTo(413);
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode()).isEqualTo(204);
        agentWs.sendText(envelope("command.update", Map.of("commandId", shotId, "status", "SUCCEEDED",
                "result", Map.of("mime", "image/jpeg", "width", 1920, "height", 1080))), true).get();
        assertThat(userL.next("command.update").get("payload").get("result").get("width").asInt()).isEqualTo(1920);

        assertThat(bytes("GET", download, null, null, intruder).statusCode()).isEqualTo(404);
        HttpResponse<byte[]> img = bytes("GET", download, null, null, user);
        assertThat(img.statusCode()).isEqualTo(200);
        assertThat(img.headers().firstValue("Content-Type").orElse("")).startsWith("image/jpeg");
        assertThat(img.body()).isEqualTo(JPEG);
        assertThat(bytes("GET", download, null, null, user).statusCode()).as("single download").isEqualTo(404);
        assertThat(bytes("PUT", upload, JPEG, "image/jpeg", pc.deviceToken()).statusCode()).as("finished")
                .isEqualTo(409);

        userWs.abort();
        agentWs.abort();
    }
}
