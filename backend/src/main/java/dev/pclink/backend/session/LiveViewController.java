package dev.pclink.backend.session;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.session.LiveViewService.CreateSession;
import dev.pclink.backend.session.LiveViewService.Frame;
import dev.pclink.backend.session.LiveViewService.SessionDto;
import dev.pclink.backend.session.LiveViewService.VideoBatch;
import dev.pclink.backend.session.LiveViewService.AudioBatch;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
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

/** Live screen view sessions (PROTOCOL.md: Sessions → Live screen view). */
@RestController
public class LiveViewController {
    private final LiveViewService live;

    public LiveViewController(LiveViewService live) {
        this.live = live;
    }

    @PostMapping("/api/v1/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionDto create(@AuthenticationPrincipal AuthPrincipal p, @RequestBody CreateSession req) {
        return live.create(p.userId(), req);
    }

    @GetMapping("/api/v1/sessions")
    public List<SessionDto> active(@AuthenticationPrincipal AuthPrincipal p) {
        return live.active(p.userId());
    }

    @DeleteMapping("/api/v1/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id) {
        live.endByUser(p.userId(), id);
    }

    @GetMapping("/api/v1/sessions/{id}/frame")
    public ResponseEntity<byte[]> frame(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                                        @RequestParam(defaultValue = "0") long after) throws InterruptedException {
        Frame f = live.nextFrame(p.userId(), id, after);
        if (f == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .header("X-Frame-Seq", Long.toString(f.seq()))
                .header("X-Frame-Width", Integer.toString(f.width()))
                .header("X-Frame-Height", Integer.toString(f.height()))
                .body(f.jpeg());
    }

    @GetMapping("/api/v1/sessions/{id}/video")
    public ResponseEntity<byte[]> video(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                                        @RequestParam(defaultValue = "0") long after) throws InterruptedException {
        VideoBatch b = live.nextVideo(p.userId(), id, after);
        if (b == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("X-Video-Seq", Long.toString(b.lastSeq()))
                .body(b.body());
    }

    @PutMapping(path = "/api/v1/agent/sessions/{id}/video", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void uploadVideo(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                            @RequestParam(defaultValue = "false") boolean key, @RequestParam int width,
                            @RequestParam int height, HttpServletRequest request)
            throws IOException, InterruptedException {
        live.putVideo(p.deviceId(), id, request.getContentLengthLong(), request.getInputStream(), key, width, height);
    }

    @GetMapping("/api/v1/sessions/{id}/audio")
    public ResponseEntity<byte[]> audio(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                                        @RequestParam(defaultValue = "0") long after) throws InterruptedException {
        AudioBatch b = live.nextAudio(p.userId(), id, after);
        if (b == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("X-Audio-Seq", Long.toString(b.lastSeq()))
                .body(b.body());
    }

    @PutMapping(path = "/api/v1/agent/sessions/{id}/audio", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void uploadAudio(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id, @RequestParam int rate,
                            @RequestParam int channels, @RequestParam(defaultValue = "PCM16") String codec,
                            HttpServletRequest request) throws IOException {
        live.putAudio(p.deviceId(), id, request.getContentLengthLong(), request.getInputStream(), rate, channels, codec);
    }

    /** 0.9.6: video and sound pushed on one long response, no request per unit (PROTOCOL.md: Stream). */
    @GetMapping("/api/v1/sessions/{id}/stream")
    public void stream(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id, jakarta.servlet.http.HttpServletResponse response)
            throws IOException, InterruptedException {
        live.checkStream(p.userId(), id);
        response.setStatus(200);
        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        try {
            live.stream(p.userId(), id, response.getOutputStream());
        } catch (IOException gone) {
            // The phone closed the stream; the session ends by itself if it does not come back.
        }
    }

    @PutMapping(path = "/api/v1/agent/sessions/{id}/frame", consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                       @RequestParam int width, @RequestParam int height, HttpServletRequest request)
            throws IOException, InterruptedException {
        live.putFrame(p.deviceId(), id, request.getContentLengthLong(), request.getInputStream(), width, height);
    }
}
