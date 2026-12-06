package dev.pclink.backend.session;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.device.Permission;
import dev.pclink.backend.ws.DevicePresence;
import dev.pclink.backend.ws.WsNotifier;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Live screen sessions (PROTOCOL.md: Live screen view, 0.6.0). The PC pushes JPEG frames (or, since 0.9.0, H.264 access
 * units) over HTTPS and the phone long-polls them. Memory only: sessions and frames are never stored.
 */
@Service
public class LiveViewService {
    public static final int MAX_FRAME_BYTES = 2 * 1024 * 1024;
    static final Duration ACCEPT_TIMEOUT = Duration.ofSeconds(20);
    static final Duration VIEWER_TIMEOUT = Duration.ofSeconds(20);
    static final long VIEWER_WAIT_MILLIS = 8_000;
    static final long FRAME_ACK_MILLIS = 3_000;
    /** Video units the PC may be ahead of the phone (0.9.0): ~130 ms at 60 fps. */
    static final int VIDEO_IN_FLIGHT = 8;
    static final int MAX_VIDEO_BATCH = 4 * 1024 * 1024;
    static final int MAX_VIDEO_BUFFER = 16 * 1024 * 1024;
    public static final String H264 = "H264";
    public static final String PCM16 = "PCM16";
    static final int MAX_AUDIO_CHUNK = 256 * 1024;
    /** Audio kept for a phone that comes back (0.9.1): about 1 s at 48 kHz stereo. */
    static final int MAX_AUDIO_KEPT = 200 * 1024;
    /** A phone behind gets only this much of the newest audio, so sound stays near the picture. */
    static final double AUDIO_CATCH_UP_SECONDS = 0.25;

    public enum State { REQUESTED, ACCEPTED, ACTIVE, ENDED, REJECTED }

    public record SessionDto(String id, String deviceId, String kind, String connectionMethod, State state,
                             Integer monitorIndex, Instant createdAt, Instant endedAt, String endReason) {
    }

    public record CreateSession(String deviceId, String kind, String connectionMethod, Integer monitorIndex, List<String> video,
                                List<String> audio) {
        public CreateSession(String deviceId, String kind, String connectionMethod, Integer monitorIndex) {
            this(deviceId, kind, connectionMethod, monitorIndex, null, null);
        }
    }

    /** A frame handed to the phone. */
    public record Frame(long seq, byte[] jpeg, int width, int height) {
    }

    /** One H.264 access unit from the PC (0.9.0). */
    record Unit(long seq, boolean key, int width, int height, byte[] data) {
    }

    /** One chunk of PCM audio from the PC (0.9.1). */
    record Chunk(long seq, int rate, int channels, byte[] pcm) {
    }

    /** Audio chunks handed to the phone: [length u32][seq u32][rate u32][channels u8][pcm] each. */
    public record AudioBatch(long lastSeq, byte[] body) {
    }

    /** Units handed to the phone: [length u32][seq u32][flags u8][width u16][height u16][data] each. */
    public record VideoBatch(long lastSeq, byte[] body) {
    }

    static final class Live {
        final UUID id;
        final UUID userId;
        final UUID deviceId;
        final int monitorIndex;
        final Instant createdAt;
        State state = State.REQUESTED;
        Instant endedAt;
        String endReason;
        Frame frame;
        long delivered;
        Instant lastViewerPoll;
        long inputWindowStart;
        int inputInWindow;
        boolean videoRequested;
        /** The codec the PC sends (0.9.0), null = JPEG frames. Set on accept; a JPEG frame switches it off. */
        String video;
        final List<Unit> units = new ArrayList<>();
        long unitBytes;
        long lastUnit;
        long videoDelivered;
        boolean audioRequested;
        /** PCM16 when the PC sends its sound (0.9.1), else null. */
        String audio;
        final java.util.ArrayDeque<Chunk> chunks = new java.util.ArrayDeque<>();
        long chunkBytes;
        long lastChunk;

        Live(UUID id, UUID userId, UUID deviceId, int monitorIndex, Instant now) {
            this.id = id;
            this.userId = userId;
            this.deviceId = deviceId;
            this.monitorIndex = monitorIndex;
            this.createdAt = now;
            this.lastViewerPoll = now;
        }

        boolean open() {
            return state == State.REQUESTED || state == State.ACCEPTED || state == State.ACTIVE;
        }

        synchronized SessionDto dto() {
            return new SessionDto(id.toString(), deviceId.toString(), "DESKTOP", "RELAY", state, monitorIndex,
                    createdAt, endedAt, endReason);
        }
    }

    private final Map<UUID, Live> sessions = new ConcurrentHashMap<>();
    private final DeviceService devices;
    private final DevicePresence presence;
    private final WsNotifier ws;
    private final AuditService audit;
    private final Clock clock;

    public LiveViewService(DeviceService devices, DevicePresence presence, WsNotifier ws, AuditService audit,
                           Clock clock) {
        this.devices = devices;
        this.presence = presence;
        this.ws = ws;
        this.audit = audit;
        this.clock = clock;
    }

    public SessionDto create(UUID userId, CreateSession req) {
        UUID deviceId = parseUuid(req.deviceId(), "deviceId");
        devices.owned(userId, deviceId);
        if (req.kind() != null && !"DESKTOP".equals(req.kind())) {
            throw ApiException.validation("kind", "Only DESKTOP is supported");
        }
        if (req.connectionMethod() != null && !"RELAY".equals(req.connectionMethod())) {
            throw ApiException.validation("connectionMethod", "Only RELAY is supported");
        }
        int monitor = req.monitorIndex() == null ? 0 : req.monitorIndex();
        if (monitor < 0 || monitor > 15) {
            throw ApiException.validation("monitorIndex", "0..15");
        }
        if (!presence.userMay(userId, deviceId, Permission.REMOTE_CONTROL)) {
            throw new ApiException(ErrorCode.PERMISSION_DENIED, "REMOTE_CONTROL permission required");
        }
        if (!ws.registry().isDeviceOnline(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_OFFLINE, "The PC is offline");
        }
        if (ws.registry().isPaused(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_PAUSED, "Remote access is paused on the PC");
        }
        for (Live other : List.copyOf(sessions.values())) {
            if (other.deviceId.equals(deviceId)) {
                end(other, "REPLACED");
            }
        }
        Live s = new Live(UUID.randomUUID(), userId, deviceId, monitor, clock.instant());
        s.videoRequested = req.video() != null && req.video().contains(H264);
        s.audioRequested = req.audio() != null && req.audio().contains(PCM16);
        sessions.put(s.id, s);
        audit.record(AuditEvent.REMOTE_SESSION_REQUESTED, userId, deviceId, Map.of("kind", "DESKTOP", "mode", "RELAY"));
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("sessionId", s.id.toString());
        request.put("userId", userId.toString());
        request.put("kind", "DESKTOP");
        request.put("connectionMethod", "RELAY");
        request.put("monitorIndex", monitor);
        request.put("permissions", devices.permissionsOf(deviceId, userId));
        request.put("iceServers", List.of());
        if (s.videoRequested) {
            request.put("video", List.of(H264));
        }
        if (s.audioRequested) {
            request.put("audio", List.of(PCM16));
        }
        ws.toDevice(deviceId, "session.request", s.id, request);
        return s.dto();
    }

    public List<SessionDto> active(UUID userId) {
        List<SessionDto> out = new ArrayList<>();
        for (Live s : sessions.values()) {
            if (s.userId.equals(userId) && s.open()) {
                out.add(s.dto());
            }
        }
        return out;
    }

    public void endByUser(UUID userId, UUID sessionId) {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        end(s, "USER_ENDED");
    }

    // ---------- from the PC (WebSocket) ----------

    public void onAccept(UUID deviceId, UUID sessionId) {
        onAccept(deviceId, sessionId, null, null);
    }

    /** {@code video}: the codec the PC will send (0.9.0); anything but one the phone asked for means JPEG frames. */
    public void onAccept(UUID deviceId, UUID sessionId, String video, String audio) {
        Live s = ownedByDevice(deviceId, sessionId);
        if (s == null) {
            return;
        }
        synchronized (s) {
            if (s.state != State.REQUESTED) {
                return;
            }
            s.state = State.ACCEPTED;
            s.video = s.videoRequested && H264.equals(video) ? H264 : null;
            s.audio = s.audioRequested && PCM16.equals(audio) ? PCM16 : null;
            s.notifyAll();
        }
        Map<String, Object> accepted = new LinkedHashMap<>();
        accepted.put("sessionId", s.id.toString());
        accepted.put("iceServers", List.of());
        if (s.video != null) {
            accepted.put("video", s.video);
        }
        if (s.audio != null) {
            accepted.put("audio", s.audio);
        }
        ws.toUser(s.userId, "session.accepted", s.id, deviceId, accepted);
    }

    /** The PC (re)connected: the agent stops its session when its connection drops, so open ones are orphans. */
    public void onDeviceConnected(UUID deviceId) {
        for (Live s : List.copyOf(sessions.values())) {
            if (s.deviceId.equals(deviceId) && s.open()) {
                end(s, "DEVICE_OFFLINE");
            }
        }
    }

    public void onReject(UUID deviceId, UUID sessionId, String reason) {
        Live s = ownedByDevice(deviceId, sessionId);
        if (s != null) {
            finish(s, State.REJECTED, reason == null || reason.isBlank() ? "PC_REJECTED" : clip(reason));
        }
    }

    public void onEnd(UUID deviceId, UUID sessionId) {
        Live s = ownedByDevice(deviceId, sessionId);
        if (s != null) {
            end(s, "PC_ENDED");
        }
    }

    // ---------- control (0.7.0) ----------

    static final int MAX_INPUT_PER_SECOND = 60;

    /** Relays one {@code session.input} from the phone to its PC; see {@link #relay}. */
    public String relayInput(UUID userId, UUID sessionId, Object payload) {
        return relay(userId, sessionId, "session.input", payload);
    }

    /**
     * Relays a phone message ({@code session.input}, {@code session.quality} since 0.8.0) to the session's PC. Returns
     * null when relayed or silently dropped (rate), else the error code to answer with.
     */
    public String relay(UUID userId, UUID sessionId, String type, Object payload) {
        Live s = sessionId == null ? null : sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            return "FORBIDDEN";
        }
        synchronized (s) {
            if (s.state != State.ACCEPTED && s.state != State.ACTIVE) {
                return "SESSION_ENDED";
            }
            long now = clock.millis();
            if (now - s.inputWindowStart >= 1000) {
                s.inputWindowStart = now;
                s.inputInWindow = 0;
            }
            if (++s.inputInWindow > MAX_INPUT_PER_SECOND) {
                return null;
            }
        }
        ws.toDevice(s.deviceId, type, s.id, payload);
        return null;
    }

    // ---------- frames ----------

    /**
     * The PC uploads a frame; returns once the phone took the previous one (one frame in flight, since 0.8.0), or after
     * {@link #FRAME_ACK_MILLIS}. Only the newest frame is kept, so an unfetched older one is simply replaced.
     */
    public void putFrame(UUID deviceId, UUID sessionId, long declaredLength, InputStream body, int width, int height)
            throws IOException, InterruptedException {
        if (declaredLength > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 2 MiB");
        }
        Live s = sessions.get(sessionId);
        if (s == null || !s.deviceId.equals(deviceId)) {
            throw ApiException.notFound("Session");
        }
        byte[] jpeg = body.readNBytes(MAX_FRAME_BYTES + 1);
        if (jpeg.length > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 2 MiB");
        }
        if (jpeg.length < 3 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8 || (jpeg[2] & 0xFF) != 0xFF) {
            throw ApiException.validation("body", "Not a JPEG image");
        }
        if (width < 1 || height < 1 || width > 8192 || height > 8192) {
            throw ApiException.validation("width", "1..8192");
        }
        long seq;
        synchronized (s) {
            if (!s.open() || s.state == State.REQUESTED) {
                throw ended(s);
            }
            if (s.video != null) {
                // The PC fell back to JPEG (its encoder failed): the phone gets VIDEO_UNAVAILABLE and polls frames.
                s.video = null;
                s.units.clear();
                s.unitBytes = 0;
            }
            seq = (s.frame == null ? 0 : s.frame.seq()) + 1;
            s.frame = new Frame(seq, jpeg, width, height);
            s.state = State.ACTIVE;
            s.notifyAll();
            long deadline = System.currentTimeMillis() + FRAME_ACK_MILLIS;
            while (s.open() && s.delivered < seq - 1) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                s.wait(left);
            }
            if (!s.open()) {
                throw ended(s);
            }
        }
    }

    /** The phone waits for a frame newer than {@code after}; null when none arrived in time. */
    public Frame nextFrame(UUID userId, UUID sessionId, long after) throws InterruptedException {
        return nextFrame(userId, sessionId, after, VIEWER_WAIT_MILLIS);
    }

    Frame nextFrame(UUID userId, UUID sessionId, long after, long waitMillis) throws InterruptedException {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        synchronized (s) {
            long deadline = System.currentTimeMillis() + waitMillis;
            while (true) {
                s.lastViewerPoll = clock.instant();
                if (!s.open()) {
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

    // ---------- video (0.9.0) ----------

    /**
     * The PC uploads one H.264 access unit (Annex B). Returns once the phone has all but the last
     * {@link #VIDEO_IN_FLIGHT} units, or after {@link #FRAME_ACK_MILLIS}. Units before the newest key unit are dropped.
     */
    public void putVideo(UUID deviceId, UUID sessionId, long declaredLength, InputStream body, boolean key, int width,
                         int height) throws IOException, InterruptedException {
        if (declaredLength > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 2 MiB");
        }
        Live s = sessions.get(sessionId);
        if (s == null || !s.deviceId.equals(deviceId)) {
            throw ApiException.notFound("Session");
        }
        byte[] data = body.readNBytes(MAX_FRAME_BYTES + 1);
        if (data.length > MAX_FRAME_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 2 MiB");
        }
        if (!startsWithStartCode(data)) {
            throw ApiException.validation("body", "Not an Annex B H.264 access unit");
        }
        if (width < 1 || height < 1 || width > 8192 || height > 8192) {
            throw ApiException.validation("width", "1..8192");
        }
        synchronized (s) {
            if (!s.open() || s.state == State.REQUESTED) {
                throw ended(s);
            }
            if (s.video == null) {
                throw new ApiException(ErrorCode.VIDEO_UNAVAILABLE, "This session sends JPEG frames");
            }
            long seq = ++s.lastUnit;
            if (key || s.unitBytes + data.length > MAX_VIDEO_BUFFER) {
                s.units.clear();
                s.unitBytes = 0;
            }
            s.units.add(new Unit(seq, key, width, height, data));
            s.unitBytes += data.length;
            s.state = State.ACTIVE;
            s.notifyAll();
            long deadline = System.currentTimeMillis() + FRAME_ACK_MILLIS;
            while (s.open() && s.video != null && s.videoDelivered < seq - VIDEO_IN_FLIGHT) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                s.wait(left);
            }
            if (!s.open()) {
                throw ended(s);
            }
        }
    }

    /** The phone waits for units newer than {@code after}; null when none arrived in time. */
    public VideoBatch nextVideo(UUID userId, UUID sessionId, long after) throws InterruptedException {
        return nextVideo(userId, sessionId, after, VIEWER_WAIT_MILLIS);
    }

    VideoBatch nextVideo(UUID userId, UUID sessionId, long after, long waitMillis) throws InterruptedException {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        synchronized (s) {
            long deadline = System.currentTimeMillis() + waitMillis;
            while (true) {
                s.lastViewerPoll = clock.instant();
                if (!s.open()) {
                    throw ended(s);
                }
                if (s.state != State.REQUESTED && s.video == null) {
                    throw new ApiException(ErrorCode.VIDEO_UNAVAILABLE, "This session sends JPEG frames");
                }
                if (!s.units.isEmpty() && s.lastUnit > after) {
                    VideoBatch batch = batch(s.units, after);
                    s.videoDelivered = Math.max(s.videoDelivered, batch.lastSeq());
                    s.notifyAll();
                    return batch;
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                s.wait(left);
            }
        }
    }

    /** The units after {@code after}, or from the newest key unit when the phone is not caught up with what is kept. */
    static VideoBatch batch(List<Unit> units, long after) {
        int start;
        long first = units.get(0).seq();
        if (after >= first - 1) {
            start = (int) (after - first + 1);
        } else {
            start = 0;
            for (int i = units.size() - 1; i >= 0; i--) {
                if (units.get(i).key()) {
                    start = i;
                    break;
                }
            }
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long last = after;
        for (int i = start; i < units.size(); i++) {
            Unit u = units.get(i);
            if (out.size() > 0 && out.size() + u.data().length + 13 > MAX_VIDEO_BATCH) {
                break;
            }
            java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(13);
            h.putInt(9 + u.data().length).putInt((int) u.seq()).put((byte) (u.key() ? 1 : 0))
                    .putShort((short) u.width()).putShort((short) u.height());
            out.writeBytes(h.array());
            out.writeBytes(u.data());
            last = u.seq();
        }
        return new VideoBatch(last, out.toByteArray());
    }

    // ---------- audio (0.9.1) ----------

    /** The PC uploads PCM16 audio; never waits. The last ~1 s is kept. */
    public void putAudio(UUID deviceId, UUID sessionId, long declaredLength, InputStream body, int rate, int channels)
            throws IOException {
        if (declaredLength > MAX_AUDIO_CHUNK) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 256 KiB");
        }
        Live s = sessions.get(sessionId);
        if (s == null || !s.deviceId.equals(deviceId)) {
            throw ApiException.notFound("Session");
        }
        if (rate < 8000 || rate > 192_000) {
            throw ApiException.validation("rate", "8000..192000");
        }
        if (channels < 1 || channels > 2) {
            throw ApiException.validation("channels", "1..2");
        }
        byte[] pcm = body.readNBytes(MAX_AUDIO_CHUNK + 1);
        if (pcm.length > MAX_AUDIO_CHUNK) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 256 KiB");
        }
        if (pcm.length == 0 || pcm.length % (2 * channels) != 0) {
            throw ApiException.validation("body", "A whole number of 16-bit frames");
        }
        synchronized (s) {
            if (!s.open() || s.state == State.REQUESTED) {
                throw ended(s);
            }
            if (s.audio == null) {
                throw new ApiException(ErrorCode.AUDIO_UNAVAILABLE, "This session has no audio");
            }
            s.chunks.addLast(new Chunk(++s.lastChunk, rate, channels, pcm));
            s.chunkBytes += pcm.length;
            while (s.chunkBytes > MAX_AUDIO_KEPT && s.chunks.size() > 1) {
                s.chunkBytes -= s.chunks.removeFirst().pcm().length;
            }
            s.notifyAll();
        }
    }

    public AudioBatch nextAudio(UUID userId, UUID sessionId, long after) throws InterruptedException {
        return nextAudio(userId, sessionId, after, VIEWER_WAIT_MILLIS);
    }

    AudioBatch nextAudio(UUID userId, UUID sessionId, long after, long waitMillis) throws InterruptedException {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        synchronized (s) {
            long deadline = System.currentTimeMillis() + waitMillis;
            while (true) {
                s.lastViewerPoll = clock.instant();
                if (!s.open()) {
                    throw ended(s);
                }
                if (s.state != State.REQUESTED && s.audio == null) {
                    throw new ApiException(ErrorCode.AUDIO_UNAVAILABLE, "This session has no audio");
                }
                if (!s.chunks.isEmpty() && s.lastChunk > after) {
                    return audioBatch(List.copyOf(s.chunks), after);
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return null;
                }
                s.wait(left);
            }
        }
    }

    /** Chunks after {@code after}; a phone that is behind (or new) gets only the newest ~250 ms. */
    static AudioBatch audioBatch(List<Chunk> chunks, long after) {
        int start = 0;
        while (start < chunks.size() && chunks.get(start).seq() <= after) {
            start++;
        }
        boolean caughtUp = after > 0 && start > 0 && chunks.get(start - 1).seq() == after;
        if (!caughtUp) {
            double seconds = 0;
            int i = chunks.size();
            while (i > start && seconds < AUDIO_CATCH_UP_SECONDS) {
                Chunk c = chunks.get(--i);
                seconds += c.pcm().length / (2.0 * c.channels() * c.rate());
            }
            start = i;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long last = after;
        for (int i = start; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(17);
            h.putInt(13 + c.pcm().length).putInt((int) c.seq()).putInt(c.rate()).put((byte) c.channels());
            out.writeBytes(h.array());
            out.writeBytes(c.pcm());
            last = c.seq();
        }
        return new AudioBatch(last, out.toByteArray());
    }

    static boolean startsWithStartCode(byte[] d) {
        return d.length > 4 && d[0] == 0 && d[1] == 0 && (d[2] == 1 || (d[2] == 0 && d[3] == 1));
    }

    /** Ends sessions whose PC went away, paused, lost the permission, never accepted, or whose phone stopped polling. */
    @Scheduled(fixedDelay = 2000, initialDelay = 2000)
    public void reap() {
        Instant now = clock.instant();
        for (Live s : List.copyOf(sessions.values())) {
            if (!s.open()) {
                if (s.endedAt != null && s.endedAt.plus(Duration.ofMinutes(2)).isBefore(now)) {
                    sessions.remove(s.id);
                }
                continue;
            }
            String reason = null;
            if (!ws.registry().isDeviceOnline(s.deviceId)) {
                reason = "DEVICE_OFFLINE";
            } else if (ws.registry().isPaused(s.deviceId)) {
                reason = "DEVICE_PAUSED";
            } else if (!presence.userMay(s.userId, s.deviceId, Permission.REMOTE_CONTROL)) {
                reason = "PERMISSION_REVOKED";
            } else if (s.state == State.REQUESTED && s.createdAt.plus(ACCEPT_TIMEOUT).isBefore(now)) {
                reason = "TIMEOUT";
            } else if (s.lastViewerPoll.plus(VIEWER_TIMEOUT).isBefore(now)) {
                reason = "VIEWER_GONE";
            }
            if (reason != null) {
                end(s, reason);
            }
        }
    }

    private void end(Live s, String reason) {
        finish(s, State.ENDED, reason);
    }

    private void finish(Live s, State state, String reason) {
        synchronized (s) {
            if (!s.open()) {
                return;
            }
            s.state = state;
            s.endReason = reason;
            s.endedAt = clock.instant();
            s.frame = null;
            s.chunks.clear();
            s.units.clear();
            s.unitBytes = 0;
            s.notifyAll();
        }
        audit.record(AuditEvent.REMOTE_SESSION_ENDED, s.userId, s.deviceId, Map.of("reason", reason));
        Map<String, Object> payload = Map.of("sessionId", s.id.toString(), "reason", reason);
        ws.toDevice(s.deviceId, "session.ended", s.id, payload);
        ws.toUser(s.userId, state == State.REJECTED ? "session.rejected" : "session.ended", s.id, s.deviceId, payload);
    }

    private Live ownedByDevice(UUID deviceId, UUID sessionId) {
        Live s = sessionId == null ? null : sessions.get(sessionId);
        return s != null && s.deviceId.equals(deviceId) ? s : null;
    }

    private static ApiException ended(Live s) {
        return new ApiException(ErrorCode.SESSION_ENDED, s.endReason == null ? "ENDED" : s.endReason);
    }

    private static String clip(String s) {
        String t = s.replaceAll("[^A-Za-z0-9_ .:-]", "");
        return t.length() > 64 ? t.substring(0, 64) : t;
    }

    private static UUID parseUuid(String s, String field) {
        try {
            return UUID.fromString(s);
        } catch (RuntimeException e) {
            throw ApiException.validation(field, "A UUID is required");
        }
    }
}
