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

/** File chunks between the phone and the PC, in memory only (PROTOCOL.md: Files, 0.9.5). */
@RestController
public class FileController {
    private final CommandService commands;

    public FileController(CommandService commands) {
        this.commands = commands;
    }

    /** FILE_READ: the executing PC uploads the chunk it read. */
    @PutMapping(path = "/api/v1/agent/commands/{commandId}/file", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void agentUpload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID commandId,
                            HttpServletRequest request) throws IOException {
        commands.acceptFileChunk(p.deviceId(), commandId, request.getContentLengthLong(), request.getInputStream());
    }

    /** FILE_WRITE: the executing PC takes the chunk the phone sent. */
    @GetMapping(path = "/api/v1/agent/commands/{commandId}/file", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> agentDownload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID commandId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(commands.takeWriteChunk(p.deviceId(), commandId));
    }

    /** FILE_WRITE: the phone hands a chunk over before creating the command that names it. */
    @PutMapping(path = "/api/v1/devices/{deviceId}/file-chunks/{chunkId}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void phoneUpload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                            @PathVariable UUID chunkId, HttpServletRequest request) throws IOException {
        commands.acceptUploadChunk(p.userId(), deviceId, chunkId, request.getContentLengthLong(), request.getInputStream());
    }

    /** FILE_READ: the owner takes the chunk once. */
    @GetMapping(path = "/api/v1/devices/{deviceId}/commands/{commandId}/file", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> phoneDownload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                                @PathVariable UUID commandId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(commands.takeReadChunk(p.userId(), deviceId, commandId));
    }
}
