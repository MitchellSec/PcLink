package dev.pclink.backend.session;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.ws.WsNotifier;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * The phone shows its own screen on one of its PCs (PROTOCOL.md: Phone screen on the PC, 0.11.0). View only. The phone
 * pushes JPEG frames over HTTPS and the PC long-polls them. Memory only: sessions and frames are never stored.
 */
@Service
public class PhoneScreenService {
    public static final int MAX_FRAME_BYTES = 1024 * 1024;
    static final int MAX_SIDE = 4096;
    static final long FRAME_ACK_MILLIS = 2_000;
    static final long VIEWER_WAIT_MILLIS = 8_000;
    static final Duration PHONE_TIMEOUT = Duration.ofSeconds(15);
    static final Duration VIEWER_TIMEOUT = Duration.ofSeconds(20);
    private static final Pattern NAME = Pattern.compile("^[^\\p{Cntrl}]{1,64}$");

    public record Started(String sessionId) {
    }

    public record Frame(long seq, byte[] jpeg, int width, int height) {
    }

    static final class Screen {
        final UUID id;
        final UUID userId;
        final UUID deviceId;
        boolean open = true;
        String endReason;
        Instant endedAt;
        Instant lastFrame;
        Instant lastViewerPoll;
        Frame frame;
        long delivered;

        Screen(UUID id, UUID userId, UUID deviceId, Instant now) {
            this.id = id;
            this.userId = userId;
            this.deviceId = deviceId;
            this.lastFrame = now;
            this.lastViewerPoll = now;
        }
    }

    private final Map<UUID, Screen> sessions = new ConcurrentHashMap<>();
    private final DeviceService devices;
    private final WsNotifier ws;
    private final AuditService audit;
    private final Clock clock;

    public PhoneScreenService(DeviceService devices, WsNotifier ws, AuditService audit, Clock clock) {
        this.devices = devices;
        this.ws = ws;
        this.audit = audit;
        this.clock = clock;
    }

    public Started start(UUID userId, UUID deviceId, String phoneName) {
        devices.owned(userId, deviceId);
        String name = phoneName == null ? "" : phoneName.strip();
        if (!NAME.matcher(name).matches()) {
            throw ApiException.validation("phoneName", "1..64 printable characters");
        }
        if (!ws.registry().isDeviceOnline(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_OFFLINE, "The PC is offline");
        }
        if (ws.registry().isPaused(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_PAUSED, "Remote access is paused on the PC");
        }
        for (Screen other : List.copyOf(sessions.values())) {
            if (other.deviceId.equals(deviceId)) {
                end(other, "REPLACED");
            }
        }
        Screen s = new Screen(UUID.randomUUID(), userId, deviceId, clock.instant());
        sessions.put(s.id, s);
        audit.record(AuditEvent.REMOTE_SESSION_REQUESTED, userId, deviceId, Map.of("kind", "PHONE_SCREEN"));
        ws.toDevice(deviceId, "phone.screen.started", s.id, Map.of("sessionId", s.id.toString(), "phoneName", name));
        return new Started(s.id.toString());
    }

    /** The phone uploads a frame; returns once the PC took the previous one, or after {@link #FRAME_ACK_MILLIS}. */
    public void putFrame(UUID userId, UUID deviceId, UUID sessionId, long declaredLength, InputStream body, int width,
                         int height) throws IOException, InterruptedException {
        if (declaredLength > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 1 MiB");
        }
        Screen s = ofUser(userId, deviceId, sessionId);
        byte[] jpeg = body.readNBytes(MAX_FRAME_BYTES + 1);
        if (jpeg.length > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 1 MiB");
        }
        if (jpeg.length < 3 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8 || (jpeg[2] & 0xFF) != 0xFF) {
            throw ApiException.validation("body", "Not a JPEG image");
        }
        if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
            throw ApiException.validation("width", "1..4096");
        }
        synchronized (s) {
            if (!s.open) {
                throw ended(s);
            }
            long seq = (s.frame == null ? 0 : s.frame.seq()) + 1;
            s.frame = new Frame(seq, jpeg, width, height);
            s.lastFrame = clock.instant();
            s.notifyAll();
            long deadline = System.currentTimeMillis() + FRAME_ACK_MILLIS;
            while (s.open && s.delivered < seq - 1) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                s.wait(left);
            }
            if (!s.open) {
                throw ended(s);
            }
        }
    }

    public void stopByUser(UUID userId, UUID deviceId, UUID sessionId) {
        end(ofUser(userId, deviceId, sessionId), "PHONE_ENDED");
    }

    /** The PC waits for a frame newer than {@code after}; null when none came in time. */
    public Frame nextFrame(UUID deviceId, UUID sessionId, long after) throws InterruptedException {
        return nextFrame(deviceId, sessionId, after, VIEWER_WAIT_MILLIS);
    }

    Frame nextFrame(UUID deviceId, UUID sessionId, long after, long waitMillis) throws InterruptedException {
        Screen s = ofDevice(deviceId, sessionId);
        synchronized (s) {
            long deadline = System.currentTimeMillis() + waitMillis;
            while (true) {
                s.lastViewerPoll = clock.instant();
                if (!s.open) {
                    throw ended(s);
                }
                if (s.frame != null && s.frame.seq() > after) {
                    s.delivered = Math.max(s.delivered, s.frame.seq());
                    s.notifyAll();
                    return s.frame;
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                s.wait(left);
            }
        }
    }

    public void stopByDevice(UUID deviceId, UUID sessionId) {
        end(ofDevice(deviceId, sessionId), "PC_ENDED");
    }

    /** Ends sessions whose PC went away or paused, whose phone stopped sending, or whose PC stopped fetching. */
    @Scheduled(fixedDelay = 2000, initialDelay = 2000)
    public void reap() {
        Instant now = clock.instant();
        for (Screen s : List.copyOf(sessions.values())) {
            if (!s.open) {
                if (s.endedAt.plus(Duration.ofMinutes(2)).isBefore(now)) {
                    sessions.remove(s.id);
                }
                continue;
            }
            String reason = null;
            if (!ws.registry().isDeviceOnline(s.deviceId)) {
                reason = "DEVICE_OFFLINE";
            } else if (ws.registry().isPaused(s.deviceId)) {
                reason = "DEVICE_PAUSED";
            } else if (s.lastFrame.plus(PHONE_TIMEOUT).isBefore(now)) {
                reason = "PHONE_GONE";
            } else if (s.lastViewerPoll.plus(VIEWER_TIMEOUT).isBefore(now)) {
                reason = "VIEWER_GONE";
            }
            if (reason != null) {
                end(s, reason);
            }
        }
    }

    private void end(Screen s, String reason) {
        synchronized (s) {
            if (!s.open) {
                return;
            }
            s.open = false;
            s.endReason = reason;
            s.endedAt = clock.instant();
            s.frame = null;
            s.notifyAll();
        }
        audit.record(AuditEvent.REMOTE_SESSION_ENDED, s.userId, s.deviceId, Map.of("kind", "PHONE_SCREEN", "reason", reason));
        Map<String, Object> payload = Map.of("sessionId", s.id.toString(), "reason", reason);
        ws.toDevice(s.deviceId, "phone.screen.ended", s.id, payload);
        ws.toUser(s.userId, "phone.screen.ended", s.id, s.deviceId, payload);
    }

    private Screen ofUser(UUID userId, UUID deviceId, UUID sessionId) {
        Screen s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId) || !s.deviceId.equals(deviceId)) {
            throw ApiException.notFound("Session");
        }
        return s;
    }

    private Screen ofDevice(UUID deviceId, UUID sessionId) {
        Screen s = sessions.get(sessionId);
        if (s == null || !s.deviceId.equals(deviceId)) {
            throw ApiException.notFound("Session");
        }
        return s;
    }

    private static ApiException ended(Screen s) {
        return new ApiException(ErrorCode.SESSION_ENDED, s.endReason == null ? "ENDED" : s.endReason);
    }
}
