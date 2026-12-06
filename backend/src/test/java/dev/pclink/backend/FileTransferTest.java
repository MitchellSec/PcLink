package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.9.5 files: strict paths, chunks both ways through memory only, FILES required, nothing in the database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=file-transfer-test")
@ActiveProfiles("test")
class FileTransferTest extends CommandTestSupport {
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void chunksGoBothWaysThroughMemoryOnly() throws Exception {
        String user = login("files-owner@example.com");
        String intruder = login("files-intruder@example.com");
        Paired pc = pair(user);
        Paired otherPc = pair(intruder);
        String dev = "/devices/" + pc.deviceId();
        String commands = dev + "/commands";

        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");

        byte[] content = "conteúdo-secreto do arquivo".getBytes(StandardCharsets.UTF_8);
        String chunkId = UUID.randomUUID().toString();
        // FILES is not granted at pairing.
        assertThat(call("POST", commands, cmd("FILE_LIST", Map.of("root", "DOCUMENTS", "path", "")), user).status())
                .isEqualTo(403);
        assertThat(bytes("PUT", dev + "/file-chunks/" + chunkId, content, "application/octet-stream", user).statusCode())
                .isEqualTo(403);
        call("PUT", dev + "/permissions", Map.of("permissions", List.of("MONITOR", "FILES"), "unattendedAccess", false), user);
        agentL.next("device.permissions");

        // Paths stay inside a root.
        for (String bad : List.of("..", "a/../../b", "/etc", "\\x", "C:/Windows", "a\u0001b", "./a")) {
            assertThat(call("POST", commands, cmd("FILE_LIST", Map.of("root", "DOCUMENTS", "path", bad)), user).status())
                    .as(bad).isEqualTo(400);
        }
        assertThat(call("POST", commands, cmd("FILE_LIST", Map.of("root", "WINDOWS", "path", "")), user).status())
                .isEqualTo(400);
        assertThat(call("POST", commands, cmd("FILE_READ", Map.of("root", "DOCUMENTS", "path", "a.txt", "offset", 0,
                "length", 4 * 1024 * 1024 + 1)), user).status()).isEqualTo(400);
        Resp list = call("POST", commands, cmd("FILE_LIST", Map.of("root", "DOCUMENTS", "path", "Notas/2026")), user);
        assertThat(list.status()).isEqualTo(202);
        agentL.next("command.execute");

        // PC → phone: FILE_READ chunk uploaded by the executing PC, taken once by the owner.
        Resp read = call("POST", commands, cmd("FILE_READ", Map.of("root", "DOCUMENTS", "path", "a.txt", "offset", 0,
                "length", 2 * 1024 * 1024)), user);
        assertThat(read.status()).isEqualTo(202);
        String readId = read.body().get("id").asString();
        agentL.next("command.execute");
        String agentFile = "/agent/commands/" + readId + "/file";
        assertThat(bytes("PUT", agentFile, content, "application/octet-stream", otherPc.deviceToken()).statusCode())
                .isEqualTo(404);
        assertThat(bytes("PUT", agentFile, content, "application/octet-stream", pc.deviceToken()).statusCode())
                .isEqualTo(204);
        assertThat(bytes("GET", commands + "/" + readId + "/file", null, null, intruder).statusCode()).isEqualTo(404);
        HttpResponse<byte[]> got = bytes("GET", commands + "/" + readId + "/file", null, null, user);
        assertThat(got.statusCode()).isEqualTo(200);
        assertThat(got.body()).isEqualTo(content);
        assertThat(bytes("GET", commands + "/" + readId + "/file", null, null, user).statusCode()).isEqualTo(404);

        // Phone → PC: the chunk is handed over first, then claimed by the FILE_WRITE command naming it.
        Map<String, Object> write = new LinkedHashMap<>();
        write.put("uploadId", UUID.randomUUID().toString());
        write.put("name", "foto.jpg");
        write.put("offset", 0);
        write.put("chunkId", chunkId);
        write.put("last", true);
        assertThat(call("POST", commands, cmd("FILE_WRITE", write), user).status()).as("chunk not sent yet").isEqualTo(400);
        assertThat(bytes("PUT", dev + "/file-chunks/" + chunkId, new byte[0], "application/octet-stream", user).statusCode())
                .isEqualTo(400);
        assertThat(bytes("PUT", "/devices/" + otherPc.deviceId() + "/file-chunks/" + chunkId, content,
                "application/octet-stream", user).statusCode()).isEqualTo(404);
        assertThat(bytes("PUT", dev + "/file-chunks/" + chunkId, content, "application/octet-stream", user).statusCode())
                .isEqualTo(204);
        for (String bad : List.of("a/b.jpg", "CON", "x:y", "nul.txt", "a?.txt", "")) {
            Map<String, Object> w = new LinkedHashMap<>(write);
            w.put("name", bad);
            assertThat(call("POST", commands, cmd("FILE_WRITE", w), user).status()).as(bad).isEqualTo(400);
        }
        // 0.10.0: an optional SHA-256 of the chunk, 64 lowercase hex characters, passed on to the agent.
        for (Object bad : List.of("abc", "A".repeat(64), 5)) {
            Map<String, Object> w = new LinkedHashMap<>(write);
            w.put("sha256", bad);
            assertThat(call("POST", commands, cmd("FILE_WRITE", w), user).status()).as("sha256 " + bad).isEqualTo(400);
        }
        String sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        write.put("sha256", sha);
        Resp created = call("POST", commands, cmd("FILE_WRITE", write), user);
        assertThat(created.status()).isEqualTo(202);
        assertThat(created.body().get("params").has("chunkId")).isFalse();
        assertThat(created.body().get("params").get("length").asInt()).isEqualTo(content.length);
        JsonNode exec = agentL.next("command.execute").get("payload");
        assertThat(exec.get("params").get("name").asString()).isEqualTo("foto.jpg");
        assertThat(exec.get("params").get("sha256").asString()).isEqualTo(sha);
        String writeId = created.body().get("id").asString();
        assertThat(call("POST", commands, cmd("FILE_WRITE", write), user).status()).as("chunk used once").isEqualTo(400);
        assertThat(bytes("GET", "/agent/commands/" + writeId + "/file", null, null, otherPc.deviceToken()).statusCode())
                .isEqualTo(404);
        assertThat(bytes("GET", "/agent/commands/" + readId + "/file", null, null, pc.deviceToken()).statusCode())
                .as("only FILE_WRITE").isEqualTo(404);
        HttpResponse<byte[]> taken = bytes("GET", "/agent/commands/" + writeId + "/file", null, null, pc.deviceToken());
        assertThat(taken.statusCode()).isEqualTo(200);
        assertThat(taken.body()).isEqualTo(content);
        assertThat(bytes("GET", "/agent/commands/" + writeId + "/file", null, null, pc.deviceToken()).statusCode())
                .isEqualTo(404);

        String everything = String.join("\n", jdbc.queryForList("SELECT params FROM command_requests", String.class));
        assertThat(everything).doesNotContain("secreto").doesNotContain(chunkId);
        agentWs.abort();
    }
}
