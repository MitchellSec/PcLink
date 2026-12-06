package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.9.4 clipboard: text goes both ways, needs CLIPBOARD, and is never written to the database. */
// Own context: the per-IP sign-up limit (5 per 10 min) is shared by every test in one context.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=clipboard-test")
@ActiveProfiles("test")
class ClipboardTest extends CommandTestSupport {
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void clipboardTextGoesBothWaysAndIsNeverStored() throws Exception {
        String user = login("clip-owner@example.com");
        String intruder = login("clip-intruder@example.com");
        Paired pc = pair(user);
        Paired otherPc = pair(intruder);
        String commands = "/devices/" + pc.deviceId() + "/commands";
        String secret = "senha-do-wifi: café ☕ 123";

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");
        Listener userL = new Listener();
        WebSocket userWs = connect(user, userL);
        userL.next("hello");

        // CLIPBOARD is not granted at pairing.
        assertThat(call("POST", commands, cmd("CLIPBOARD_GET", Map.of()), user).status()).isEqualTo(403);
        call("PUT", "/devices/" + pc.deviceId() + "/permissions", Map.of("permissions",
                List.of("MONITOR", "CLIPBOARD"), "unattendedAccess", false), user);
        agentL.next("device.permissions");

        // Strict params.
        assertThat(call("POST", commands, cmd("CLIPBOARD_SET", Map.of("text", "")), user).status()).isEqualTo(400);
        assertThat(call("POST", commands, cmd("CLIPBOARD_SET", Map.of("text", "x".repeat(10_001))), user).status())
                .isEqualTo(400);
        assertThat(call("POST", commands, cmd("CLIPBOARD_GET", Map.of("text", "x")), user).status()).isEqualTo(400);

        // Phone → PC: the PC gets the text; the API and the database only know its length.
        Resp set = call("POST", commands, cmd("CLIPBOARD_SET", Map.of("text", secret)), user);
        assertThat(set.status()).isEqualTo(202);
        assertThat(set.body().get("params").get("length").asInt()).isEqualTo(secret.length());
        assertThat(set.body().get("params").has("text")).isFalse();
        assertThat(agentL.next("command.execute").get("payload").get("params").get("text").asString()).isEqualTo(secret);

        // PC → phone: upload by the executing PC only, a result with the length only, one download by the owner.
        Resp get = call("POST", commands, cmd("CLIPBOARD_GET", Map.of()), user);
        String getId = get.body().get("id").asString();
        agentL.next("command.execute");
        String upload = "/agent/commands/" + getId + "/clipboard";
        String download = commands + "/" + getId + "/clipboard";
        byte[] text = secret.getBytes(StandardCharsets.UTF_8);
        assertThat(bytes("GET", download, null, null, user).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, text, "text/plain; charset=utf-8", otherPc.deviceToken()).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", upload, text, "text/plain; charset=utf-8", user).statusCode()).isEqualTo(403);
        assertThat(bytes("PUT", "/agent/commands/" + set.body().get("id").asString() + "/clipboard", text,
                "text/plain; charset=utf-8", pc.deviceToken()).statusCode()).as("only CLIPBOARD_GET").isEqualTo(404);
        assertThat(bytes("PUT", upload, text, "text/plain; charset=utf-8", pc.deviceToken()).statusCode()).isEqualTo(204);
        // Even if a PC put the text in the result, only length and truncated are kept and relayed.
        agentWs.sendText(envelope("command.update", Map.of("commandId", getId, "status", "SUCCEEDED",
                "result", Map.of("length", secret.length(), "truncated", false, "text", secret))), true).get();
        JsonNode update = userL.next("command.update").get("payload");
        assertThat(update.get("result").get("length").asInt()).isEqualTo(secret.length());
        assertThat(update.get("result").has("text")).isFalse();

        assertThat(bytes("GET", download, null, null, intruder).statusCode()).isEqualTo(404);
        HttpResponse<byte[]> got = bytes("GET", download, null, null, user);
        assertThat(got.statusCode()).isEqualTo(200);
        assertThat(got.headers().firstValue("Content-Type").orElse("")).startsWith("text/plain");
        assertThat(new String(got.body(), StandardCharsets.UTF_8)).isEqualTo(secret);
        assertThat(bytes("GET", download, null, null, user).statusCode()).as("single download").isEqualTo(404);

        String everything = String.join("\n", jdbc.queryForList("SELECT params FROM command_requests", String.class))
                + String.join("\n", jdbc.queryForList("SELECT COALESCE(result, '') FROM command_results", String.class));
        assertThat(everything).doesNotContain("senha-do-wifi");

        userWs.abort();
        agentWs.abort();
    }
}
