package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** Power commands end to end: permission, params schema, nonce, routing to the agent, updates back to the app. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PowerCommandsTest extends CommandTestSupport {
    @Test
    void powerCommandsAreCheckedRoutedAndReported() throws Exception {
        String user = login("power-owner@example.com");
        String intruder = login("power-intruder@example.com");

        Paired pc = pair(user);
        String deviceId = pc.deviceId();
        String device = pc.deviceToken();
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
