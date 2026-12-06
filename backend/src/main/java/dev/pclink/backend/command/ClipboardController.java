package dev.pclink.backend.command;

import dev.pclink.backend.auth.AuthPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Clipboard text: uploaded by the executing PC, downloaded once by the owner (PROTOCOL.md: Clipboard, 0.9.4). */
@RestController
public class ClipboardController {
    private static final MediaType TEXT_UTF8 = new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8);
    private final CommandService commands;

    public ClipboardController(CommandService commands) {
        this.commands = commands;
    }

    @PutMapping(path = "/api/v1/agent/commands/{commandId}/clipboard", consumes = MediaType.TEXT_PLAIN_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID commandId,
                       HttpServletRequest request) throws IOException {
        commands.acceptClipboard(p.deviceId(), commandId, request.getContentLengthLong(), request.getInputStream());
    }

    @GetMapping(path = "/api/v1/devices/{deviceId}/commands/{commandId}/clipboard", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                           @PathVariable UUID commandId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(TEXT_UTF8)
                .body(commands.takeClipboard(p.userId(), deviceId, commandId));
    }
}
