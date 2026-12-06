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
    private final FileChunkStore files;
    private final UploadChunkStore uploads;
    /** Longest text a phone may put on the PC's clipboard (it travels inside {@code command.execute}). */
    static final int MAX_CLIPBOARD_SET_CHARS = 10_000;

    public CommandService(CommandRequestRepository requests, CommandResultRepository results, DeviceService devices,
                          DevicePresence presence, AuditService audit, WsNotifier ws, Clock clock, ScreenshotStore screenshots,
                          ClipboardStore clipboard, FileChunkStore files, UploadChunkStore uploads) {
        this.clipboard = clipboard;
        this.files = files;
        this.uploads = uploads;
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
        // 0.10.1: clipboard pictures travel as files in Downloads\PC Link, so they need FILES as well.
        if (needsFiles(type, params) && !presence.userMay(userId, deviceId, dev.pclink.backend.device.Permission.FILES)) {
            audit.record(AuditEvent.COMMAND_PERMISSION_DENIED, userId, deviceId, Map.of("type", type.name()));
            throw new ApiException(ErrorCode.PERMISSION_DENIED, "FILES permission required");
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
        Map<String, Object> stored = type == CommandType.CLIPBOARD_SET && params.get("text") instanceof String text
                ? Map.of("length", text.length()) : params;
        byte[] chunk = null;
        if (type == CommandType.FILE_WRITE) {
            // The chunk the phone handed over moves to this command; the stored params keep its length, not its id.
            chunk = uploads.take(UploadChunkStore.key(userId, deviceId, UUID.fromString((String) params.get("chunkId"))), now);
            if (chunk == null) {
                throw ApiException.validation("params.chunkId", "No such chunk (never sent, already used or expired)");
            }
            Map<String, Object> w = new LinkedHashMap<>(params);
            w.remove("chunkId");
            w.put("length", chunk.length);
            stored = w;
            params = w;
        }
        CommandRequest c = requests.save(new CommandRequest(userId, deviceId, type, Json.write(stored), req.nonce(),
                now, now.plus(TTL)));
        audit.record(AuditEvent.COMMAND_REQUESTED, userId, deviceId, Map.of("type", type.name()));
        if (chunk != null && !files.put(c.getId(), chunk, now)) {
            throw ApiException.rateLimited(10);
        }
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
                // 0.10.1: the name of the picture the PC saved in Downloads\PC Link (a file name, no picture bytes).
                String image = r.path("imageFile").asString(null);
                if (image != null && CLIPBOARD_IMAGE_NAME.matcher(image).matches()) {
                    safe.put("imageFile", image);
                }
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
        files.purge(now);
        uploads.purge(now);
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

    // ---------- files (0.9.5) ----------

    /** FILE_READ: the executing PC uploads the chunk it read. */
    public void acceptFileChunk(UUID deviceId, UUID commandId, long declaredLength, InputStream body) throws IOException {
        CommandRequest c = requests.findById(commandId)
                .filter(r -> r.getExecutorDeviceId().equals(deviceId) && r.getType() == CommandType.FILE_READ)
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus().terminal()) {
            throw new ApiException(ErrorCode.CONFLICT, "The command already finished");
        }
        if (!files.put(commandId, readChunk(declaredLength, body, 0), clock.instant())) {
            throw ApiException.rateLimited(10);
        }
    }

    /** FILE_WRITE: the executing PC takes the phone's chunk, once. */
    public byte[] takeWriteChunk(UUID deviceId, UUID commandId) {
        CommandRequest c = requests.findById(commandId)
                .filter(r -> r.getExecutorDeviceId().equals(deviceId) && r.getType() == CommandType.FILE_WRITE)
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus().terminal()) {
            throw new ApiException(ErrorCode.CONFLICT, "The command already finished");
        }
        byte[] chunk = files.take(c.getId(), clock.instant());
        if (chunk == null) {
            throw ApiException.notFound("File chunk");
        }
        return chunk;
    }

    /** FILE_WRITE: the phone hands a chunk over before creating the command; same checks as creating a command. */
    public void acceptUploadChunk(UUID userId, UUID deviceId, UUID chunkId, long declaredLength, InputStream body)
            throws IOException {
        devices.owned(userId, deviceId);
        if (!presence.userMay(userId, deviceId, CommandType.FILE_WRITE.permission())) {
            audit.record(AuditEvent.COMMAND_PERMISSION_DENIED, userId, deviceId, Map.of("type", "FILE_WRITE"));
            throw new ApiException(ErrorCode.PERMISSION_DENIED, "FILES permission required");
        }
        if (!ws.registry().isDeviceOnline(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_OFFLINE, "The PC is offline");
        }
        if (ws.registry().isPaused(deviceId)) {
            throw new ApiException(ErrorCode.DEVICE_PAUSED, "Remote access is paused on the PC");
        }
        byte[] chunk = readChunk(declaredLength, body, 1);
        if (!uploads.put(UploadChunkStore.key(userId, deviceId, chunkId), chunk, clock.instant())) {
            throw ApiException.rateLimited(10);
        }
    }

    /** FILE_READ: the owner takes the chunk once. */
    public byte[] takeReadChunk(UUID userId, UUID deviceId, UUID commandId) {
        devices.owned(userId, deviceId);
        CommandRequest c = requests.findByIdAndUserIdAndDeviceId(commandId, userId, deviceId)
                .filter(r -> r.getType() == CommandType.FILE_READ)
                .orElseThrow(() -> ApiException.notFound("Command"));
        byte[] chunk = files.take(c.getId(), clock.instant());
        if (chunk == null) {
            throw ApiException.notFound("File chunk");
        }
        return chunk;
    }

    private static byte[] readChunk(long declaredLength, InputStream body, int min) throws IOException {
        if (declaredLength > FileChunkStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 4 MiB");
        }
        byte[] data = body.readNBytes(FileChunkStore.MAX_BYTES + 1);
        if (data.length > FileChunkStore.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "At most 4 MiB");
        }
        if (data.length < min) {
            throw ApiException.validation("body", "Empty chunk");
        }
        return data;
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
            case CLIPBOARD_SET -> Set.of("text", "imageFile");
            case CLIPBOARD_GET -> Set.of("image");
            case FILE_LIST -> Set.of("root", "path");
            case FILE_READ -> Set.of("root", "path", "offset", "length");
            case FILE_WRITE -> Set.of("uploadId", "name", "offset", "chunkId", "last", "sha256", "dir");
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
                if (in.containsKey("imageFile") && !in.containsKey("text")) {
                    // 0.10.1: a picture the phone just sent to Downloads\PC Link.
                    String n = fileName(in.get("imageFile"), "params.imageFile");
                    if (!IMAGE_NAME.matcher(n).matches()) {
                        throw ApiException.validation("params.imageFile", "A .png, .jpg, .jpeg, .bmp or .gif file name");
                    }
                    out.put("imageFile", n);
                } else {
                    if (!(in.get("text") instanceof String t) || t.isEmpty() || t.length() > MAX_CLIPBOARD_SET_CHARS
                            || in.containsKey("imageFile")) {
                        throw ApiException.validation("params.text", "Required, 1.." + MAX_CLIPBOARD_SET_CHARS + " characters");
                    }
                    out.put("text", t);
                }
            }
            case CLIPBOARD_GET -> {
                if (in.containsKey("image")) {
                    if (!(in.get("image") instanceof Boolean b)) {
                        throw ApiException.validation("params.image", "Must be true or false");
                    }
                    out.put("image", b);
                }
            }
            case FILE_LIST -> {
                out.put("root", root(in));
                out.put("path", path(in, true));
            }
            case FILE_READ -> {
                out.put("root", root(in));
                out.put("path", path(in, false));
                out.put("offset", longIn(in, "offset", 0, Long.MAX_VALUE));
                out.put("length", intIn(in, "length", 1, FileChunkStore.MAX_BYTES));
            }
            case FILE_WRITE -> {
                out.put("uploadId", uuidParam(in, "uploadId"));
                out.put("name", fileName(in));
                out.put("offset", longIn(in, "offset", 0, Long.MAX_VALUE));
                out.put("chunkId", uuidParam(in, "chunkId"));
                if (!(in.get("last") instanceof Boolean last)) {
                    throw ApiException.validation("params.last", "Must be true or false");
                }
                out.put("last", last);
                // 0.10.0: optional SHA-256 of the chunk, checked by the agent.
                if (in.containsKey("sha256")) {
                    if (!(in.get("sha256") instanceof String h) || !h.matches("^[0-9a-f]{64}$")) {
                        throw ApiException.validation("params.sha256", "Must be 64 lowercase hex characters");
                    }
                    out.put("sha256", h);
                }
                // 0.10.1: an optional folder inside Downloads\PC Link.
                if (in.containsKey("dir")) {
                    out.put("dir", dir(in.get("dir")));
                }
            }
            default -> {
            }
        }
        return out;
    }

    static final Set<String> FILE_ROOTS = Set.of("DESKTOP", "DOCUMENTS", "DOWNLOADS", "PICTURES", "MUSIC", "VIDEOS");
    private static final java.util.regex.Pattern BAD_NAME_CHARS = java.util.regex.Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final java.util.regex.Pattern RESERVED_NAME =
            java.util.regex.Pattern.compile("(?i)^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$");

    private static String root(Map<String, Object> in) {
        if (!(in.get("root") instanceof String r) || !FILE_ROOTS.contains(r)) {
            throw ApiException.validation("params.root", "Must be one of " + FILE_ROOTS);
        }
        return r;
    }

    /** A path relative to a root: no "..", no drive or stream colon, no leading separator, no control characters. */
    static String path(Map<String, Object> in, boolean allowEmpty) {
        if (!(in.get("path") instanceof String p) || p.length() > 1024 || (!allowEmpty && p.isEmpty())
                || p.startsWith("/") || p.startsWith("\\") || p.contains(":") || p.chars().anyMatch(Character::isISOControl)
                || java.util.Arrays.stream(p.split("[/\\\\]")).anyMatch(s -> s.equals("..") || s.equals("."))) {
            throw ApiException.validation("params.path", "A relative path inside the root, at most 1024 characters");
        }
        return p;
    }

    /** What the PC names a saved clipboard picture (PROTOCOL.md, 0.10.1), "(2)" and so on when the name was taken. */
    static final java.util.regex.Pattern CLIPBOARD_IMAGE_NAME =
            java.util.regex.Pattern.compile("^clipboard-[0-9]{8}-[0-9]{6}( \\([0-9]{1,4}\\))?\\.png$");
    private static final java.util.regex.Pattern IMAGE_NAME = java.util.regex.Pattern.compile("(?i)^.+\\.(png|jpe?g|bmp|gif)$");

    /** CLIPBOARD_SET with a picture, or CLIPBOARD_GET asking for one, also needs FILES (0.10.1). */
    static boolean needsFiles(CommandType type, Map<String, Object> params) {
        return (type == CommandType.CLIPBOARD_SET && params.containsKey("imageFile"))
                || (type == CommandType.CLIPBOARD_GET && Boolean.TRUE.equals(params.get("image")));
    }

    /** A folder inside Downloads\PC Link: "/" separated, 1..8 valid names, at most 400 characters. */
    static String dir(Object raw) {
        if (!(raw instanceof String d) || d.isEmpty() || d.length() > 400 || d.split("/", -1).length > 8) {
            throw ApiException.validation("params.dir", "1..8 folder names separated by /, at most 400 characters");
        }
        for (String p : d.split("/", -1)) {
            fileName(p, "params.dir");
        }
        return d;
    }

    static String fileName(Map<String, Object> in) {
        return fileName(in.get("name"), "params.name");
    }

    static String fileName(Object raw, String field) {
        if (!(raw instanceof String n) || n.isBlank() || n.length() > 200 || BAD_NAME_CHARS.matcher(n).find()
                || RESERVED_NAME.matcher(n).matches() || n.equals(".") || n.equals("..") || n.endsWith(".") || n.endsWith(" ")) {
            throw ApiException.validation(field, "A file name, 1..200 characters, no \\ / : * ? \" < > |");
        }
        return n;
    }

    private static String uuidParam(Map<String, Object> in, String key) {
        if (!(in.get(key) instanceof String s) || uuid(s) == null) {
            throw ApiException.validation("params." + key, "Must be a UUID");
        }
        return s;
    }

    private static long longIn(Map<String, Object> in, String key, long min, long max) {
        Object v = in.get(key);
        if (!(v instanceof Integer || v instanceof Long) || ((Number) v).longValue() < min || ((Number) v).longValue() > max) {
            throw ApiException.validation("params." + key, "Must be an integer " + min + ".." + max);
        }
        return ((Number) v).longValue();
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
