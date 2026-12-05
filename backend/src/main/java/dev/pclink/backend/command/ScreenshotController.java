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

/** Screenshot bytes: uploaded by the executing PC, downloaded once by the owner (PROTOCOL.md: Screenshot image path). */
@RestController
public class ScreenshotController {
    private final CommandService commands;

    public ScreenshotController(CommandService commands) {
        this.commands = commands;
    }

    @PutMapping(path = "/api/v1/agent/commands/{commandId}/screenshot", consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID commandId,
                       HttpServletRequest request) throws IOException {
        commands.acceptScreenshot(p.deviceId(), commandId, request.getContentLengthLong(), request.getInputStream());
    }

    @GetMapping(path = "/api/v1/devices/{deviceId}/commands/{commandId}/screenshot", produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                           @PathVariable UUID commandId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .body(commands.takeScreenshot(p.userId(), deviceId, commandId));
    }
}
