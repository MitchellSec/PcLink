package dev.pclink.backend.command;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.Json;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.ws.DevicePresence;
import dev.pclink.backend.ws.WsNotifier;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Commands for a PC (PROTOCOL.md §1 Commands). The backend checks ownership, the permission, the params schema, the
 * per-user nonce and that the PC is online; the agent re-validates everything before acting. A command is never
 * queued for an offline PC (a shutdown arriving hours later would be a surprise) and expires after 60 s.
 */
@Service
public class CommandService {
    public static final Duration TTL = Duration.ofSeconds(60);
    private static final int MAX_RESULT_CHARS = 64 * 1024;
    /** Statuses an agent may report, and from which states. */
    private static final Set<CommandStatus> DEVICE_STATUSES =
            EnumSet.of(CommandStatus.RECEIVED, CommandStatus.RUNNING, CommandStatus.SUCCEEDED, CommandStatus.FAILED,
                    CommandStatus.EXPIRED);

    private final CommandRequestRepository requests;
    private final CommandResultRepository results;
    private final DeviceService devices;
    private final DevicePresence presence;
    private final AuditService audit;
    private final WsNotifier ws;
    private final Clock clock;
    private final ScreenshotStore screenshots;
    private final ClipboardStore clipboard;
    /** Longest text a phone may put on the PC's clipboard (it travels inside {@code command.execute}). */
    static final int MAX_CLIPBOARD_SET_CHARS = 10_000;

    public CommandService(CommandRequestRepository requests, CommandResultRepository results, DeviceService devices,
                          DevicePresence presence, AuditService audit, WsNotifier ws, Clock clock, ScreenshotStore screenshots,
                          ClipboardStore clipboard) {
        this.clipboard = clipboard;
        this.requests = requests;
        this.results = results;
        this.devices = devices;
        this.presence = presence;
        this.audit = audit;
        this.ws = ws;
        this.clock = clock;
        this.screenshots = screenshots;
    }

    @Transactional
    public CommandDtos.CommandDto create(UUID userId, UUID deviceId, CommandDtos.CreateCommand req) {
        devices.owned(userId, deviceId);
        CommandType type = parseType(req.type());
        Map<String, Object> params = validateParams(type, req.params());
        if (!presence.userMay(userId, deviceId, type.permission())) {
            audit.record(AuditEvent.COMMAND_PERMISSION_DENIED, userId, deviceId, Map.of("type", type.name()));
            throw new ApiException(ErrorCode.PERMISSION_DENIED, type.permission() + " permission required");
        }
        if (requests.existsByUserIdAndNonce(userId, req.nonce())) {
            audit.record(AuditEvent.COMMAND_REPLAY_REJECTED, userId, deviceId, Map.of("type", type.name()));
            throw new ApiException(ErrorCode.REPLAY_DETECTED, "Nonce already used");
        }
        if (!ws.registry().isDeviceOnline(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_OFFLINE, "The PC is offline");
        }
        if (ws.registry().isPaused(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_PAUSED, "Remote access is paused on the PC");
        }
        Instant now = clock.instant();
        // Clipboard text is never stored (SECURITY.md): the command keeps its length, the PC gets the text once.
        Map<String, Object> stored = type == CommandType.CLIPBOARD_SET
                ? Map.of("length", ((String) params.get("text")).length()) : params;
        CommandRequest c = requests.save(new CommandRequest(userId, deviceId, type, Json.write(stored), req.nonce(),
                now, now.plus(TTL)));
        audit.record(AuditEvent.COMMAND_REQUESTED, userId, deviceId, Map.of("type", type.name()));
        CommandDtos.CommandDto dto = toDto(c, null);
        Map<String, Object> execute = executePayload(dto, userId);
        execute.put("params", params);
        DeviceService.afterCommit(() -> ws.toDevice(deviceId, "command.execute", null, execute));
        return dto;
    }

    @Transactional(readOnly = true)
    public CommandDtos.CommandDto get(UUID userId, UUID deviceId, UUID commandId) {
        devices.owned(userId, deviceId);
        CommandRequest c = requests.findByIdAndUserIdAndDeviceId(commandId, userId, deviceId)
                .orElseThrow(() -> ApiException.notFound("Command"));
        return toDto(c, results.findByCommandId(c.getId()).orElse(null));
    }

    /** Only a command the PC has not started can be cancelled; a running power action is the PC's to abort. */
    @Transactional
    public CommandDtos.CommandDto cancel(UUID userId, UUID deviceId, UUID commandId) {
        devices.owned(userId, deviceId);
        CommandRequest c = requests.findByIdAndUserIdAndDeviceId(commandId, userId, deviceId)
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus() == CommandStatus.PENDING || c.getStatus() == CommandStatus.RECEIVED) {
            c.moveTo(CommandStatus.CANCELLED, clock.instant());
            audit.record(AuditEvent.COMMAND_CANCELLED, userId, deviceId, Map.of("type", c.getType().name()));
        } else if (!c.getStatus().terminal()) {
            throw new ApiException(ErrorCode.CONFLICT, "The command is already running");
        }
        return toDto(c, results.findByCommandId(c.getId()).orElse(null));
    }

    /** {@code command.update} from an agent: only the executing PC may report, and a finished command stays finished. */
    @Transactional
    public void onDeviceUpdate(UUID deviceId, JsonNode payload) {
        UUID commandId = uuid(payload.path("commandId").asString(null));
        CommandStatus status = parseStatus(payload.path("status").asString(null));
        if (commandId == null || status == null || !DEVICE_STATUSES.contains(status)) {
            return;
        }
        CommandRequest c = requests.findById(commandId).orElse(null);
        if (c == null || !c.getExecutorDeviceId().equals(deviceId) || c.getStatus().terminal()) {
            return;
        }
        Instant now = clock.instant();
        c.moveTo(status, now);
        String result = null;
        String error = null;
        if (status.terminal()) {
            JsonNode r = payload.get("result");
            if (c.getType() == CommandType.CLIPBOARD_GET && r != null && !r.isNull()) {
                // Only the length is kept: the text itself went through the clipboard path, in memory.
                Map<String, Object> safe = new LinkedHashMap<>();
                safe.put("length", Math.max(0, r.path("length").asInt(0)));
                safe.put("truncated", r.path("truncated").asBoolean(false));
                result = Json.write(safe);
            } else if (r != null && !r.isNull()) {
                result = Json.write(r);
                if (result.length() > MAX_RESULT_CHARS) {
                    result = null;
                    error = "Result too large";
                }
            }
            String e = payload.path("error").asString(null);
            if (e != null) {
                error = e.length() > 1024 ? e.substring(0, 1024) : e;
            }
            results.save(new CommandResult(c.getId(), result, error, now));
        }
        Map<String, Object> update = updatePayload(c.getId(), status, result, error);
        UUID userId = c.getUserId();
        UUID target = c.getDeviceId();
        DeviceService.afterCommit(() -> ws.toUser(userId, "command.update", null, target, update));
    }

    /** Commands the PC never finished in time end as EXPIRED, so the app can stop waiting. */
    @Scheduled(fixedDelay = 10_000)
    @Transactional
    public void expire() {
        Instant now = clock.instant();
        screenshots.purge(now);
        clipboard.purge(now);
        List<CommandRequest> stale = requests.findByStatusInAndExpiresAtBefore(
                List.of(CommandStatus.PENDING, CommandStatus.RECEIVED), now);
        for (CommandRequest c : stale) {
            c.moveTo(CommandStatus.EXPIRED, now);
            Map<String, Object> update = updatePayload(c.getId(), CommandStatus.EXPIRED, null, null);
            UUID userId = c.getUserId();
            UUID target = c.getDeviceId();
            DeviceService.afterCommit(() -> ws.toUser(userId, "command.update", null, target, update));
        }
    }

    // ---------- screenshots ----------

    /** The executing PC uploads the JPEG of a SCREENSHOT command it has not finished yet. */
    public void acceptScreenshot(UUID deviceId, UUID commandId, long declaredLength, InputStream body)
            throws IOException {
        if (declaredLength > ScreenshotStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 4 MiB");
        }
        CommandRequest c = requests.findById(commandId)
                .filter(r -> r.getExecutorDeviceId().equals(deviceId) && r.getType() == CommandType.SCREENSHOT)
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus().terminal()) {
            throw new ApiException(ErrorCode.CONFLICT, "The command already finished");
        }
        byte[] jpeg = body.readNBytes(ScreenshotStore.MAX_BYTES + 1);
        if (jpeg.length > ScreenshotStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 4 MiB");
        }
        if (jpeg.length < 3 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8 || (jpeg[2] & 0xFF) != 0xFF) {
            throw ApiException.validation("body", "Not a JPEG image");
        }
        if (!screenshots.put(commandId, jpeg, clock.instant())) {
            throw ApiException.rateLimited(10);
        }
    }

    /** The owner downloads the image once; afterwards (or after 2 min) it is gone. */
    public byte[] takeScreenshot(UUID userId, UUID deviceId, UUID commandId) {
        devices.owned(userId, deviceId);
        CommandRequest c = requests.findByIdAndUserIdAndDeviceId(commandId, userId, deviceId)
                .filter(r -> r.getType() == CommandType.SCREENSHOT)
                .orElseThrow(() -> ApiException.notFound("Command"));
        byte[] jpeg = screenshots.take(c.getId(), clock.instant());
        if (jpeg == null) {
            throw ApiException.notFound("Screenshot");
        }
        audit.record(AuditEvent.SCREENSHOT_DOWNLOADED, userId, deviceId, Map.of("bytes", jpeg.length));
        return jpeg;
    }

    // ---------- clipboard (0.9.4) ----------

    public void acceptClipboard(UUID deviceId, UUID commandId, long declaredLength, InputStream body) throws IOException {
        if (declaredLength > ClipboardStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 1 MiB");
        }
        CommandRequest c = requests.findById(commandId)
                .filter(r -> r.getExecutorDeviceId().equals(deviceId) && r.getType() == CommandType.CLIPBOARD_GET)
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus().terminal()) {
            throw new ApiException(ErrorCode.CONFLICT, "The command already finished");
        }
        byte[] text = body.readNBytes(ClipboardStore.MAX_BYTES + 1);
        if (text.length > ClipboardStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 1 MiB");
        }
        if (!clipboard.put(commandId, text, clock.instant())) {
            throw ApiException.rateLimited(10);
        }
    }

    /** The owner takes the text once; afterwards (or after 2 min) it is gone. */
    public byte[] takeClipboard(UUID userId, UUID deviceId, UUID commandId) {
        devices.owned(userId, deviceId);
        CommandRequest c = requests.findByIdAndUserIdAndDeviceId(commandId, userId, deviceId)
                .filter(r -> r.getType() == CommandType.CLIPBOARD_GET)
                .orElseThrow(() -> ApiException.notFound("Command"));
        byte[] text = clipboard.take(c.getId(), clock.instant());
        if (text == null) {
            throw ApiException.notFound("Clipboard");
        }
        audit.record(AuditEvent.CLIPBOARD_DOWNLOADED, userId, deviceId, Map.of("bytes", text.length));
        return text;
    }

    // ---------- validation ----------

    static CommandType parseType(String raw) {
        CommandType type;
        try {
            type = raw == null ? null : CommandType.valueOf(raw);
        } catch (IllegalArgumentException e) {
            type = null;
        }
        if (type == null) {
            throw ApiException.validation("type", "Unknown command type");
        }
        if (!type.supported()) {
            throw ApiException.validation("type", "Not supported by this server yet");
        }
        return type;
    }

    static final Set<String> MEDIA_KEYS =
            Set.of("PLAY_PAUSE", "NEXT", "PREVIOUS", "STOP", "VOLUME_UP", "VOLUME_DOWN", "MUTE");

    /** Strict params schema (PROTOCOL.md §1 Commands): no unknown keys, typed and ranged values. */
    static Map<String, Object> validateParams(CommandType type, Map<String, Object> raw) {
        Map<String, Object> in = raw == null ? Map.of() : raw;
        Set<String> allowed = switch (type) {
            case POWER_SHUTDOWN, POWER_RESTART -> Set.of("delaySeconds");
            case PROCESS_KILL -> Set.of("pid", "name");
            case MEDIA_KEY -> Set.of("key");
            case MEDIA_SET_VOLUME -> Set.of("level");
            case SCREENSHOT -> Set.of("monitorIndex");
            case CLIPBOARD_SET -> Set.of("text");
            default -> Set.of();
        };
        for (String key : in.keySet()) {
            if (!allowed.contains(key)) {
                throw ApiException.validation("params." + key, "Unexpected parameter");
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        switch (type) {
            case POWER_SHUTDOWN, POWER_RESTART -> out.put("delaySeconds",
                    in.get("delaySeconds") == null ? 0 : intIn(in, "delaySeconds", 0, 600));
            case PROCESS_KILL -> {
                out.put("pid", intIn(in, "pid", 1, Integer.MAX_VALUE));
                if (!(in.get("name") instanceof String n) || n.isBlank() || n.length() > 260) {
                    throw ApiException.validation("params.name", "Required, at most 260 characters");
                }
                out.put("name", n);
            }
            case MEDIA_KEY -> {
                if (!(in.get("key") instanceof String k) || !MEDIA_KEYS.contains(k)) {
                    throw ApiException.validation("params.key", "Must be one of " + MEDIA_KEYS);
                }
                out.put("key", k);
            }
            case MEDIA_SET_VOLUME -> out.put("level", intIn(in, "level", 0, 100));
            case SCREENSHOT -> out.put("monitorIndex", intIn(in, "monitorIndex", 0, 31));
            case CLIPBOARD_SET -> {
                if (!(in.get("text") instanceof String t) || t.isEmpty() || t.length() > MAX_CLIPBOARD_SET_CHARS) {
                    throw ApiException.validation("params.text", "Required, 1.." + MAX_CLIPBOARD_SET_CHARS + " characters");
                }
                out.put("text", t);
            }
            default -> {
            }
        }
        return out;
    }

    private static int intIn(Map<String, Object> in, String key, int min, int max) {
        if (!(in.get(key) instanceof Integer i) || i < min || i > max) {
            throw ApiException.validation("params." + key, "Must be an integer " + min + ".." + max);
        }
        return i;
    }

    // ---------- mapping ----------

    CommandDtos.CommandDto toDto(CommandRequest c, CommandResult r) {
        JsonNode result = r == null || r.getResult() == null ? null : Json.parse(r.getResult());
        return new CommandDtos.CommandDto(c.getId(), c.getDeviceId(), c.getType().name(), Json.parse(c.getParams()),
                c.getStatus().name(), result, r == null ? null : r.getError(), c.getCreatedAt(), c.getExpiresAt(),
                c.getCompletedAt());
    }

    /** CommandDto plus the issuing user, so the agent checks that user's permission snapshot. */
    private static Map<String, Object> executePayload(CommandDtos.CommandDto dto, UUID userId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", dto.id().toString());
        m.put("deviceId", dto.deviceId().toString());
        m.put("userId", userId.toString());
        m.put("type", dto.type());
        m.put("params", dto.params());
        m.put("status", dto.status());
        m.put("createdAt", dto.createdAt().toString());
        m.put("expiresAt", dto.expiresAt().toString());
        return m;
    }

    private static Map<String, Object> updatePayload(UUID id, CommandStatus status, String result, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("commandId", id.toString());
        m.put("status", status.name());
        if (result != null) {
            m.put("result", Json.parse(result));
        }
        if (error != null) {
            m.put("error", error);
        }
        return m;
    }

    private static CommandStatus parseStatus(String raw) {
        try {
            return raw == null ? null : CommandStatus.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static UUID uuid(String raw) {
        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
