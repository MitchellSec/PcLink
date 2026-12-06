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
    /** AAC in ADTS frames (0.9.6), ~128 kbit/s. */
    public static final String AAC = "AAC";
    static final long STREAM_KEEPALIVE_MILLIS = 2_000;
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
    record Chunk(long seq, int rate, int channels, byte[] pcm, boolean aac, double seconds) {
        Chunk(long seq, int rate, int channels, byte[] pcm) {
            this(seq, rate, channels, pcm, false, pcm.length / (2.0 * channels * rate));
        }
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
        /** The audio codecs the phone can play, best first (PCM16 since 0.9.1, AAC since 0.9.6). */
        List<String> audioOffered = List.of();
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
        s.audioOffered = req.audio() == null ? List.of() : req.audio().stream().filter(a -> AAC.equals(a) || PCM16.equals(a)).distinct().toList();
        s.audioRequested = !s.audioOffered.isEmpty();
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
            request.put("audio", s.audioOffered);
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
            s.audio = audio != null && s.audioOffered.contains(audio) ? audio : null;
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
        putAudio(deviceId, sessionId, declaredLength, body, rate, channels, PCM16);
    }

    /** {@code codec}: PCM16 (0.9.1) or AAC ADTS frames (0.9.6), whichever the session agreed on. */
    public void putAudio(UUID deviceId, UUID sessionId, long declaredLength, InputStream body, int rate, int channels,
                         String codec) throws IOException {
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
        boolean aac = AAC.equals(codec);
        int adtsFrames = aac ? adtsFrames(pcm) : 0;
        if (aac ? adtsFrames <= 0 : pcm.length == 0 || pcm.length % (2 * channels) != 0) {
            throw ApiException.validation("body", aac ? "Whole ADTS frames" : "A whole number of 16-bit frames");
        }
        synchronized (s) {
            if (!s.open() || s.state == State.REQUESTED) {
                throw ended(s);
            }
            if (s.audio == null || aac != AAC.equals(s.audio)) {
                throw new ApiException(ErrorCode.AUDIO_UNAVAILABLE, "This session has no audio in this format");
            }
            s.chunks.addLast(aac ? new Chunk(++s.lastChunk, rate, channels, pcm, true, adtsFrames * 1024.0 / rate)
                    : new Chunk(++s.lastChunk, rate, channels, pcm));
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
                if (s.state != State.REQUESTED && !PCM16.equals(s.audio)) {
                    // AAC (0.9.6) is only sent on the stream; this older path carries PCM.
                    throw new ApiException(ErrorCode.AUDIO_UNAVAILABLE, "This session has no PCM audio");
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
                seconds += c.seconds();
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

    /** Whole ADTS frames in {@code d}, or -1 when it is not a clean run of them. */
    static int adtsFrames(byte[] d) {
        int n = 0;
        int i = 0;
        while (i < d.length) {
            if (d.length - i < 7 || (d[i] & 0xFF) != 0xFF || (d[i + 1] & 0xF6) != 0xF0) {
                return -1;
            }
            int len = ((d[i + 3] & 0x03) << 11) | ((d[i + 4] & 0xFF) << 3) | ((d[i + 5] & 0xFF) >> 5);
            if (len < 7 || i + len > d.length) {
                return -1;
            }
            i += len;
            n++;
        }
        return n;
    }

    // ---------- stream (0.9.6) ----------

    /**
     * One live stream to the phone: video units and audio chunks pushed as they arrive, with no request per unit
     * (PROTOCOL.md: Live screen view → Stream). Writes {@code [length u32][type u8][payload]} records to {@code out}
     * until the session ends or the phone goes away (an {@link IOException} from {@code out}).
     */
    /** Errors (404 / 410) before the stream's headers go out. */
    public void checkStream(UUID userId, UUID sessionId) {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        synchronized (s) {
            if (!s.open()) {
                throw ended(s);
            }
        }
    }

    public void stream(UUID userId, UUID sessionId, java.io.OutputStream out) throws IOException, InterruptedException {
        Live s = sessions.get(sessionId);
        if (s == null || !s.userId.equals(userId)) {
            throw ApiException.notFound("Session");
        }
        synchronized (s) {
            s.lastViewerPoll = clock.instant();
            if (!s.open()) {
                throw ended(s);
            }
        }
        long videoSeq = 0;
        long audioSeq = 0;
        boolean first = true;
        while (true) {
            java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();
            String endReason = null;
            synchronized (s) {
                long deadline = System.currentTimeMillis() + STREAM_KEEPALIVE_MILLIS;
                while (s.open() && !(first && s.state != State.REQUESTED) && !(s.video != null && !s.units.isEmpty() && s.lastUnit > videoSeq)
                        && !(s.audio != null && !s.chunks.isEmpty() && s.lastChunk > audioSeq)
                        && System.currentTimeMillis() < deadline) {
                    s.wait(Math.max(1, deadline - System.currentTimeMillis()));
                }
                s.lastViewerPoll = clock.instant();
                if (!s.open()) {
                    endReason = s.endReason == null ? "ENDED" : s.endReason;
                } else {
                    if (first && s.state != State.REQUESTED) {
                        first = false;
                        writeRecord(pending, 5, (s.video == null ? "" : s.video) + "," + (s.audio == null ? "" : s.audio));
                    }
                    if (s.video != null && !s.units.isEmpty() && s.lastUnit > videoSeq) {
                        VideoBatch b = batch(s.units, videoSeq);
                        streamVideo(pending, b.body());
                        videoSeq = b.lastSeq();
                    }
                    if (s.audio != null && !s.chunks.isEmpty() && s.lastChunk > audioSeq) {
                        List<Chunk> list = List.copyOf(s.chunks);
                        int start = 0;
                        while (start < list.size() && list.get(start).seq() <= audioSeq) {
                            start++;
                        }
                        boolean caughtUp = audioSeq > 0 && start > 0 && list.get(start - 1).seq() == audioSeq;
                        if (!caughtUp) {
                            double seconds = 0;
                            int i = list.size();
                            while (i > start && seconds < AUDIO_CATCH_UP_SECONDS) {
                                seconds += list.get(--i).seconds();
                            }
                            start = i;
                        }
                        for (int i = start; i < list.size(); i++) {
                            Chunk c = list.get(i);
                            java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(10);
                            h.putInt((int) c.seq()).put((byte) (c.aac() ? 1 : 0)).putInt(c.rate()).put((byte) c.channels());
                            writeRecord(pending, 2, h.array(), c.pcm());
                            audioSeq = c.seq();
                        }
                    }
                }
            }
            if (endReason != null) {
                writeRecord(pending, 4, endReason);
                out.write(pending.toByteArray());
                out.flush();
                return;
            }
            if (pending.size() == 0) {
                writeRecord(pending, 3, "");
            }
            out.write(pending.toByteArray());
            out.flush();
            synchronized (s) {
                // Written to the socket: the PC may encode the next units (same back-pressure as the polled path).
                s.videoDelivered = Math.max(s.videoDelivered, videoSeq);
                s.notifyAll();
            }
        }
    }

    /** Re-frames polled-format video records ([length][seq][flags][w][h][au]) as stream records of type 1. */
    private static void streamVideo(java.io.ByteArrayOutputStream out, byte[] batch) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(batch);
        while (b.remaining() >= 4) {
            int len = b.getInt();
            byte[] rec = new byte[len];
            b.get(rec);
            writeRecord(out, 1, rec);
        }
    }

    private static void writeRecord(java.io.ByteArrayOutputStream out, int type, String text) {
        writeRecord(out, type, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void writeRecord(java.io.ByteArrayOutputStream out, int type, byte[]... parts) {
        int len = 1;
        for (byte[] p : parts) {
            len += p.length;
        }
        out.writeBytes(java.nio.ByteBuffer.allocate(5).putInt(len).put((byte) type).array());
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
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
