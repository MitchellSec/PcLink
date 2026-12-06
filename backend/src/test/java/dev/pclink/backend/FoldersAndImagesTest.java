package dev.pclink.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.WebSocket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** 0.10.1: FILE_WRITE into a folder, clipboard pictures as files, which then also need FILES. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=folders-images-test")
@ActiveProfiles("test")
class FoldersAndImagesTest extends CommandTestSupport {

    @Test
    void foldersAndClipboardPictures() throws Exception {
        String user = login("folders-owner@example.com");
        Paired pc = pair(user);
        String dev = "/devices/" + pc.deviceId();
        String commands = dev + "/commands";
        Listener agentL = new Listener();
        WebSocket agentWs = connect(pc.deviceToken(), agentL);
        agentL.next("device.permissions");

        // Clipboard only: a picture also needs FILES; text does not.
        call("PUT", dev + "/permissions", Map.of("permissions", List.of("MONITOR", "CLIPBOARD"), "unattendedAccess", false), user);
        agentL.next("device.permissions");
        assertThat(call("POST", commands, cmd("CLIPBOARD_GET", Map.of("image", true)), user).status()).isEqualTo(403);
        assertThat(call("POST", commands, cmd("CLIPBOARD_SET", Map.of("imageFile", "a.png")), user).status()).isEqualTo(403);
        assertThat(call("POST", commands, cmd("CLIPBOARD_GET", Map.of()), user).status()).isEqualTo(202);
        agentL.next("command.execute");

        call("PUT", dev + "/permissions", Map.of("permissions", List.of("MONITOR", "CLIPBOARD", "FILES"), "unattendedAccess", false), user);
        agentL.next("device.permissions");
        for (Object bad : List.of("a.txt", "x/a.png", "CON.png", "", 5)) {
            assertThat(call("POST", commands, cmd("CLIPBOARD_SET", Map.of("imageFile", bad)), user).status()).as("" + bad).isEqualTo(400);
        }
        assertThat(call("POST", commands, cmd("CLIPBOARD_SET", Map.of("imageFile", "a.png", "text", "x")), user).status())
                .as("one of the two").isEqualTo(400);
        assertThat(call("POST", commands, cmd("CLIPBOARD_GET", Map.of("image", "yes")), user).status()).isEqualTo(400);
        Resp set = call("POST", commands, cmd("CLIPBOARD_SET", Map.of("imageFile", "Foto 1.JPG")), user);
        assertThat(set.status()).isEqualTo(202);
        assertThat(set.body().get("params").get("imageFile").asString()).isEqualTo("Foto 1.JPG");
        assertThat(agentL.next("command.execute").get("payload").get("params").get("imageFile").asString()).isEqualTo("Foto 1.JPG");
        // The PC names the picture it saved; only a name of the expected form is kept and passed on.
        for (String[] c : List.of(new String[] {"clipboard-20261206-161022.png", "clipboard-20261206-161022.png"},
                new String[] {"clipboard-20261206-161022 (2).png", "clipboard-20261206-161022 (2).png"},
                new String[] {"../segredo.png", null}, new String[] {"clipboard-1.png", null})) {
            Resp get = call("POST", commands, cmd("CLIPBOARD_GET", Map.of("image", true)), user);
            assertThat(get.status()).isEqualTo(202);
            String getId = get.body().get("id").asString();
            assertThat(agentL.next("command.execute").get("payload").get("params").get("image").asBoolean()).isTrue();
            agentWs.sendText(envelope("command.update", Map.of("commandId", getId, "status", "SUCCEEDED",
                    "result", Map.of("length", 0, "truncated", false, "imageFile", c[0]))), true).get();
            JsonNode result = null;
            for (int i = 0; i < 50 && (result == null || result.isNull()); i++) {
                Thread.sleep(50);
                result = call("GET", commands + "/" + getId, null, user).body().get("result");
            }
            assertThat(result).as(c[0]).isNotNull();
            if (c[1] == null) {
                assertThat(result.has("imageFile")).as(c[0]).isFalse();
            } else {
                assertThat(result.get("imageFile").asString()).isEqualTo(c[1]);
            }
        }

        // FILE_WRITE with a folder inside Downloads\PC Link.
        Map<String, Object> write = new LinkedHashMap<>();
        write.put("uploadId", UUID.randomUUID().toString());
        write.put("name", "a.txt");
        write.put("offset", 0);
        write.put("last", true);
        // Params are checked before the chunk is claimed, so one chunk serves every refused folder.
        String chunkId = UUID.randomUUID().toString();
        assertThat(bytes("PUT", dev + "/file-chunks/" + chunkId, new byte[] {1, 2}, "application/octet-stream", user).statusCode()).isEqualTo(204);
        write.put("chunkId", chunkId);
        for (Object bad : List.of("", "../x", "a//b", "/a", "a/", "a\\b", "a/CON", "1/2/3/4/5/6/7/8/9", "x".repeat(401), 3)) {
            Map<String, Object> w = new LinkedHashMap<>(write);
            w.put("dir", bad);
            assertThat(call("POST", commands, cmd("FILE_WRITE", w), user).status()).as("dir " + bad).isEqualTo(400);
        }
        write.put("dir", "Fotos/Viagem 2026");
        assertThat(call("POST", commands, cmd("FILE_WRITE", write), user).status()).isEqualTo(202);
        JsonNode exec = agentL.next("command.execute").get("payload");
        assertThat(exec.get("params").get("dir").asString()).isEqualTo("Fotos/Viagem 2026");
        agentWs.abort();
    }
}
