package dev.pclink.backend.session;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.session.PhoneScreenService.Frame;
import dev.pclink.backend.session.PhoneScreenService.Started;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Phone screen on the PC (PROTOCOL.md: Sessions → Phone screen on the PC, 0.11.0). */
@RestController
public class PhoneScreenController {
    private final PhoneScreenService screens;

    public PhoneScreenController(PhoneScreenService screens) {
        this.screens = screens;
    }

    public record StartRequest(String phoneName) {
    }

    @PostMapping("/api/v1/devices/{id}/phone-screen")
    @ResponseStatus(HttpStatus.CREATED)
    public Started start(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id, @RequestBody StartRequest req) {
        return screens.start(p.userId(), id, req == null ? null : req.phoneName());
    }

    @PutMapping(path = "/api/v1/devices/{id}/phone-screen/{sid}/frame", consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void frame(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id, @PathVariable UUID sid,
                      @RequestParam int width, @RequestParam int height, HttpServletRequest request)
            throws IOException, InterruptedException {
        screens.putFrame(p.userId(), id, sid, request.getContentLengthLong(), request.getInputStream(), width, height);
    }

    @DeleteMapping("/api/v1/devices/{id}/phone-screen/{sid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stop(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id, @PathVariable UUID sid) {
        screens.stopByUser(p.userId(), id, sid);
    }

    @GetMapping("/api/v1/agent/phone-screen/{sid}/frame")
    public ResponseEntity<byte[]> next(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID sid,
                                       @RequestParam(defaultValue = "0") long after) throws InterruptedException {
        Frame f = screens.nextFrame(p.deviceId(), sid, after);
        if (f == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .header("X-Frame-Seq", Long.toString(f.seq()))
                .header("X-Frame-Width", Integer.toString(f.width()))
                .header("X-Frame-Height", Integer.toString(f.height()))
                .body(f.jpeg());
    }

    @DeleteMapping("/api/v1/agent/phone-screen/{sid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stopByPc(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID sid) {
        screens.stopByDevice(p.deviceId(), sid);
    }
}
