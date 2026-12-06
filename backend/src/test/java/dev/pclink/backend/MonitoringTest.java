package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pclink.backend.telemetry.TelemetryService;
import java.net.http.WebSocket;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.5.0 reliable monitoring: stored telemetry history and "pause remote access" from the PC. */
// Own context: the per-IP sign-up limit (5 per 10 min) is shared by every test in one context.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=monitoring-test")
@ActiveProfiles("test")
class MonitoringTest extends CommandTestSupport {
    @Autowired
    TelemetryService telemetry;

    static Map<String, Object> sample(double cpu) {
        return Map.of("ts", "2026-12-05T12:00:00Z",
                "cpu", Map.of("name", "Test CPU", "usagePercent", cpu),
                "gpus", List.of(Map.of("name", "iGPU", "usagePercent", 3.0), Map.of("name", "dGPU", "usagePercent", 41.0)),
                "memory", Map.of("usagePercent", 52.5),
                "disks", List.of(Map.of("name", "C:", "totalBytes", 1000, "freeBytes", 250),
                        Map.of("name", "D:", "totalBytes", 2000, "freeBytes", 1500)),
                "network", List.of(), "system", Map.of("hostname", "DESKTOP-P"));
    }

    @Test
    void telemetryHistoryIsStoredEveryFiveMinutesAndScopedToTheOwner() throws Exception {
        String user = login("monitor-owner@example.com");
        String intruder = login("monitor-intruder@example.com");
        Paired pc = pair(user);
        String base = "/devices/" + pc.deviceId() + "/telemetry";

        assertThat(call("GET", base + "/latest", null, user).status()).isEqualTo(404);
        assertThat(call("GET", base + "/history", null, user).body().size()).isZero();

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        agentWs.sendText(envelope("telemetry.sample", sample(12.5)), true).join();
        // Same 5-minute slot: not stored again.
        agentWs.sendText(envelope("telemetry.sample", sample(99.0)), true).join();

        JsonNode history = null;
        for (int i = 0; i < 50; i++) {
            history = call("GET", base + "/history?hours=24", null, user).body();
            if (history.size() > 0) {
                break;
            }
            Thread.sleep(100);
        }
        Thread.sleep(300);
        history = call("GET", base + "/history?hours=24", null, user).body();
        assertThat(history.size()).isEqualTo(1);
        JsonNode point = history.get(0);
        assertThat(point.get("cpuUsagePercent").asDouble()).isEqualTo(12.5);
        assertThat(point.get("cpuTemperatureC").isNull()).isTrue(); // never invented
        assertThat(point.get("memoryUsagePercent").asDouble()).isEqualTo(52.5);
        assertThat(point.get("gpuUsagePercent").asDouble()).isEqualTo(41.0);
        assertThat(point.get("minDiskFreePercent").asDouble()).isEqualTo(25.0);
        assertThat(point.get("capturedAt").asString()).isNotBlank();

        Resp latest = call("GET", base + "/latest", null, user);
        assertThat(latest.status()).isEqualTo(200);
        assertThat(latest.body().get("cpu").get("usagePercent").asDouble()).isEqualTo(12.5);
        assertThat(latest.body().get("deviceId").asString()).isEqualTo(pc.deviceId());

        // Validation, ownership and the MONITOR permission.
        assertThat(call("GET", base + "/history?hours=0", null, user).status()).isEqualTo(400);
        assertThat(call("GET", base + "/history?hours=169", null, user).status()).isEqualTo(400);
        assertThat(call("GET", base + "/history", null, intruder).status()).isEqualTo(404);
        assertThat(call("GET", base + "/latest", null, intruder).status()).isEqualTo(404);
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions", List.of(),
                "unattendedAccess", false), user);
        Resp denied = call("GET", base + "/history", null, user);
        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.body().get("code").asString()).isEqualTo("PERMISSION_DENIED");

        // Retention job runs without touching fresh data.
        assertThat(telemetry.purge()).isZero();
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }

    @Test
    void pausedPcRefusesCommandsAndTheOwnerSeesIt() throws Exception {
        String user = login("pause-owner@example.com");
        Paired pc = pair(user);
        String commands = "/devices/" + pc.deviceId() + "/commands";
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions",
                List.of("MONITOR", "MEDIA"), "unattendedAccess", false), user);

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");
        assertThat(call("GET", "/devices/" + pc.deviceId(), null, user).body().get("paused").asBoolean()).isFalse();

        // Malformed state is rejected.
        agentWs.sendText(envelope("device.state", Map.of("paused", "yes")), true).join();
        assertThat(agentL.next("error").get("payload").get("code").asString()).isEqualTo("VALIDATION_FAILED");

        agentWs.sendText(envelope("device.state", Map.of("paused", true)), true).join();
        JsonNode status = userL.next("device.status").get("payload");
        assertThat(status.get("paused").asBoolean()).isTrue();
        assertThat(status.get("online").asBoolean()).isTrue();
        assertThat(call("GET", "/devices/" + pc.deviceId(), null, user).body().get("paused").asBoolean()).isTrue();

        Resp refused = call("POST", commands, cmd("MEDIA_INFO", Map.of()), user);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().get("code").asString()).isEqualTo("DEVICE_PAUSED");

        // Users cannot pause a PC on its behalf.
        userWs.sendText(envelope("device.state", Map.of("paused", false)), true).join();
        assertThat(userL.next("error").get("payload").get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(call("GET", "/devices/" + pc.deviceId(), null, user).body().get("paused").asBoolean()).isTrue();

        agentWs.sendText(envelope("device.state", Map.of("paused", false)), true).join();
        assertThat(userL.next("device.status").get("payload").get("paused").asBoolean()).isFalse();
        assertThat(call("POST", commands, cmd("MEDIA_INFO", Map.of()), user).status()).isEqualTo(202);
        assertThat(agentL.next("command.execute").get("payload").get("type").asString()).isEqualTo("MEDIA_INFO");

        // Paused, then reconnected: a new connection starts unpaused until the agent says otherwise.
        agentWs.sendText(envelope("device.state", Map.of("paused", true)), true).join();
        userL.next("device.status");
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
        assertThat(userL.next("device.status").get("payload").get("paused").asBoolean()).isFalse();
        Listener agentL2 = new Listener();
        WebSocket agentWs2 = connect(pc.deviceToken(), agentL2);
        agentL2.next("device.permissions");
        assertThat(call("GET", "/devices/" + pc.deviceId(), null, user).body().get("paused").asBoolean()).isFalse();
        agentWs2.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
        userWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }

    @Test
    void lockScreenAddressesAndTailscaleReachTheOwner() throws Exception {
        String user = login("facts-owner@example.com");
        Paired pc = pair(user);
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");
        String device = "/devices/" + pc.deviceId();
        assertThat(call("GET", device, null, user).body().get("locked").asBoolean()).isFalse();

        agentWs.sendText(envelope("device.state", Map.of("paused", false, "locked", true,
                "addresses", List.of("192.168.0.20", "not-an-ip", "10.0.0.5"),
                "tailscale", Map.of("state", "RUNNING", "ip", "100.64.0.10", "account", "owner@example.com",
                        "tailnet", "example.ts.net"))), true).join();
        JsonNode status = userL.next("device.status").get("payload");
        assertThat(status.get("locked").asBoolean()).isTrue();
        JsonNode dto = call("GET", device, null, user).body();
        assertThat(dto.get("locked").asBoolean()).isTrue();
        assertThat(dto.get("addresses").toString()).isEqualTo("[\"192.168.0.20\",\"10.0.0.5\"]");
        assertThat(dto.get("tailscaleIp").asString()).isEqualTo("100.64.0.10");
        assertThat(dto.get("tailscale").get("state").asString()).isEqualTo("RUNNING");
        // The account and tailnet are dropped by the server (0.9.11, privacy).
        assertThat(dto.get("tailscale").get("account").isNull()).isTrue();
        assertThat(dto.get("tailscale").get("tailnet").isNull()).isTrue();

        // Unlocked: the owner is told; an unknown Tailscale state is dropped.
        agentWs.sendText(envelope("device.state", Map.of("paused", false, "locked", false,
                "tailscale", Map.of("state", "HACKED"))), true).join();
        assertThat(userL.next("device.status").get("payload").get("locked").asBoolean()).isFalse();
        dto = call("GET", device, null, user).body();
        assertThat(dto.get("tailscale").isNull()).isTrue();

        // Offline: nothing of it is shown any more.
        agentWs.sendText(envelope("device.state", Map.of("paused", false, "locked", true)), true).join();
        userL.next("device.status");
        agentWs.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
        userL.next("device.status");
        assertThat(call("GET", device, null, user).body().get("locked").asBoolean()).isFalse();
        userWs.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
    }
}
