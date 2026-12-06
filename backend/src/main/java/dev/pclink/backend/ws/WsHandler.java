package dev.pclink.backend.ws;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.command.CommandService;
import dev.pclink.backend.common.Json;
import dev.pclink.backend.config.PcLinkProperties;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.device.Permission;
import dev.pclink.backend.session.LiveViewService;
import dev.pclink.backend.telemetry.TelemetryService;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Protocol v1 WebSocket endpoint (PROTOCOL.md §2). Authenticated by a single-use ticket during the handshake.
 * Handles presence, the replay guard, live telemetry fan-out and command updates; session signaling arrives in
 * stages 4–6.
 */
@Component
public class WsHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(WsHandler.class);

    private final WsRegistry registry;
    private final WsMessages messages;
    private final WsNotifier notifier;
    private final DevicePresence presence;
    private final PcLinkProperties properties;
    private final Clock clock;
    private final CommandService commands;
    private final DeviceService devices;
    private final TelemetryService telemetry;
    private final AuditService audit;
    private final LiveViewService live;
    /** message id -> first-seen epoch millis (replay guard). */
    private final Map<String, Long> seenIds = new ConcurrentHashMap<>();

    public WsHandler(WsRegistry registry, WsMessages messages, WsNotifier notifier, DevicePresence presence,
                     PcLinkProperties properties, Clock clock, CommandService commands, DeviceService devices,
                     TelemetryService telemetry, AuditService audit, LiveViewService live) {
        this.live = live;
        this.telemetry = telemetry;
        this.audit = audit;
        this.commands = commands;
        this.devices = devices;
        this.registry = registry;
        this.messages = messages;
        this.notifier = notifier;
        this.presence = presence;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        AuthPrincipal p = WsRegistry.principalOf(raw);
        raw.setTextMessageSizeLimit(properties.getWs().getMaxMessageBytes());
        WebSocketSession session = registry.register(raw, properties.getWs().getMaxMessageBytes() * 4);
        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("protocolVersion", WsMessages.PROTOCOL_VERSION);
        hello.put("principal", p.isDevice() ? "device" : "user");
        hello.put("serverTime", clock.instant().toString());
        registry.send(session, messages.envelope("hello", null, null, hello));
        if (p.isDevice()) {
            Instant seen = presence.markSeen(p.id()).orElse(null);
            if (seen == null) {
                registry.closeQuietly(session, new CloseStatus(4004, "Device removed"));
                return;
            }
            notifier.toUser(p.ownerId(), "device.status", null, p.id(),
                    DeviceService.statusPayload(p.id(), true, seen));
            // A (re)connected agent has no live session running: any the server still holds for it is over.
            live.onDeviceConnected(p.id());
            // The agent re-checks every command against its own copy of the owner's permissions: refresh it.
            Map<String, Object> perms = new LinkedHashMap<>();
            perms.put("userId", p.ownerId().toString());
            perms.put("permissions", devices.permissionsOf(p.id(), p.ownerId()));
            perms.put("unattendedAccess", devices.isUnattended(p.id()));
            notifier.toDevice(p.id(), "device.permissions", null, perms);
            if (registry.hasSubscribers(p.id())) {
                notifier.toDevice(p.id(), "telemetry.subscribe", null, Map.of("deviceId", p.id().toString()));
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        WebSocketSession session = registry.get(raw.getId());
        if (session == null) {
            return;
        }
        AuthPrincipal p = WsRegistry.principalOf(raw);
        JsonNode env;
        try {
            env = Json.parse(message.getPayload());
        } catch (RuntimeException e) {
            reply(session, "VALIDATION_FAILED", "Malformed JSON", null);
            return;
        }
        String id = text(env, "id");
        String type = text(env, "type");
        if (env == null || !env.isObject() || env.path("v").asInt(0) != WsMessages.PROTOCOL_VERSION
                || id == null || id.length() > 64 || type == null) {
            reply(session, "VALIDATION_FAILED", "Invalid envelope", id);
            return;
        }
        if (!freshAndUnique(id, text(env, "ts"))) {
            reply(session, "REPLAY_DETECTED", "Duplicate or stale message", id);
            return;
        }
        JsonNode payload = env.path("payload");
        switch (type) {
            case "telemetry.subscribe", "telemetry.unsubscribe" -> {
                if (!p.isUser()) {
                    reply(session, "FORBIDDEN", "User connection required", id);
                    return;
                }
                UUID deviceId = uuid(text(payload, "deviceId"));
                if (deviceId == null) {
                    reply(session, "VALIDATION_FAILED", "deviceId required", id);
                } else if (type.endsWith("unsubscribe")) {
                    unsubscribe(deviceId, raw.getId());
                } else if (!presence.userMay(p.userId(), deviceId, Permission.MONITOR)) {
                    reply(session, "PERMISSION_DENIED", "MONITOR permission required", id);
                } else if (registry.addSubscriber(deviceId, raw.getId())) {
                    notifier.toDevice(deviceId, "telemetry.subscribe", null, Map.of("deviceId", deviceId.toString()));
                }
            }
            case "telemetry.sample" -> {
                if (!p.isDevice() || !payload.isObject()) {
                    reply(session, "FORBIDDEN", "Device connection required", id);
                    return;
                }
                // The sample always carries the authenticated device id; a device cannot speak for another.
                ((ObjectNode) payload).put("deviceId", p.id().toString());
                registry.fanOutTelemetry(p.id(), messages.envelope("telemetry.sample", null, p.id(), payload));
                telemetry.onSample(p.id(), payload, Json.write(payload));
            }
            case "device.state" -> {
                if (!p.isDevice() || !payload.path("paused").isBoolean()) {
                    reply(session, "VALIDATION_FAILED", "Device connection and boolean paused required", id);
                    return;
                }
                boolean paused = payload.path("paused").asBoolean();
                boolean pauseChanged = registry.setPaused(p.id(), paused);
                if (pauseChanged) {
                    audit.record(paused ? AuditEvent.REMOTE_ACCESS_PAUSED : AuditEvent.REMOTE_ACCESS_RESUMED,
                            p.ownerId(), p.id(), null);
                }
                DeviceFacts facts = DeviceFacts.parse(payload);
                boolean lockChanged = registry.setFacts(p.id(), facts);
                if (pauseChanged || lockChanged) {
                    Instant seen = presence.markSeen(p.id()).orElse(null);
                    notifier.toUser(p.ownerId(), "device.status", null, p.id(),
                            DeviceService.statusPayload(p.id(), true, seen, paused, facts.locked()));
                }
            }
            case "session.input" -> {
                UUID sessionId = uuid(text(payload, "sessionId"));
                if (!p.isUser() || !payload.isObject() || text(payload, "t") == null) {
                    reply(session, "VALIDATION_FAILED", "User connection, sessionId and t required", id);
                    return;
                }
                String error = live.relayInput(p.userId(), sessionId, payload);
                if (error != null) {
                    reply(session, error, "Input not relayed", id);
                }
            }
            case "session.quality" -> {
                UUID sessionId = uuid(text(payload, "sessionId"));
                String quality = text(payload, "quality");
                if (!p.isUser() || !payload.isObject() || quality == null
                        || !java.util.Set.of("AUTO", "SHARP", "FAST").contains(quality)) {
                    reply(session, "VALIDATION_FAILED", "User connection, sessionId and quality AUTO|SHARP|FAST required", id);
                    return;
                }
                String error = live.relay(p.userId(), sessionId, "session.quality", payload);
                if (error != null) {
                    reply(session, error, "Quality not relayed", id);
                }
            }
            case "session.accept", "session.reject", "session.end" -> {
                UUID sessionId = uuid(text(payload, "sessionId"));
                if (!p.isDevice() || sessionId == null) {
                    reply(session, "VALIDATION_FAILED", "Device connection and sessionId required", id);
                    return;
                }
                switch (type) {
                    case "session.accept" -> live.onAccept(p.id(), sessionId, text(payload, "video"), text(payload, "audio"));
                    case "session.reject" -> live.onReject(p.id(), sessionId, text(payload, "reason"));
                    default -> live.onEnd(p.id(), sessionId);
                }
            }
            case "command.update" -> {
                if (!p.isDevice() || !payload.isObject()) {
                    reply(session, "FORBIDDEN", "Device connection required", id);
                    return;
                }
                commands.onDeviceUpdate(p.id(), payload);
            }
            default -> reply(session, "VALIDATION_FAILED", "Unsupported message type", id);
        }
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        session.getAttributes().put(WsRegistry.ATTR_LAST_PONG, clock.millis());
        WebSocketSession decorated = registry.get(session.getId());
        if (decorated != null) {
            decorated.getAttributes().put(WsRegistry.ATTR_LAST_PONG, clock.millis());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        AuthPrincipal p = WsRegistry.principalOf(raw);
        boolean wasCurrentDevice = registry.unregister(raw);
        if (p == null) {
            return;
        }
        if (p.isDevice()) {
            if (wasCurrentDevice) {
                presence.markSeen(p.id()).ifPresent(seen -> notifier.toUser(p.ownerId(), "device.status", null,
                        p.id(), DeviceService.statusPayload(p.id(), false, seen)));
            }
        } else {
            for (UUID deviceId : registry.removeSubscriber(raw.getId())) {
                notifier.toDevice(deviceId, "telemetry.unsubscribe", null, Map.of("deviceId", deviceId.toString()));
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WS transport error on {}: {}", session.getId(), exception.getMessage());
    }

    private void unsubscribe(UUID deviceId, String wsId) {
        if (registry.removeSubscriber(deviceId, wsId)) {
            notifier.toDevice(deviceId, "telemetry.unsubscribe", null, Map.of("deviceId", deviceId.toString()));
        }
    }

    /** Rejects ids seen within the replay window and timestamps outside the allowed clock skew. */
    boolean freshAndUnique(String id, String ts) {
        long now = clock.millis();
        if (ts != null) {
            try {
                long skew = Math.abs(Instant.parse(ts).toEpochMilli() - now);
                if (skew > properties.getWs().getMaxClockSkew().toMillis()) {
                    return false;
                }
            } catch (DateTimeParseException e) {
                return false;
            }
        } else {
            return false;
        }
        return seenIds.putIfAbsent(id, now) == null;
    }

    private void reply(WebSocketSession session, String code, String message, String refId) {
        registry.send(session, messages.error(code, message, refId));
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v == null || !v.isString() ? null : v.asString();
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Pings every connection; closes those that have not answered within the idle timeout. */
    @Scheduled(fixedDelayString = "${pclink.ws.ping-interval:25s}")
    public void pingAndReap() {
        long now = clock.millis();
        long idle = properties.getWs().getIdleTimeout().toMillis();
        for (WebSocketSession s : List.copyOf(registry.all())) {
            Object last = s.getAttributes().get(WsRegistry.ATTR_LAST_PONG);
            if (last instanceof Long l && now - l > idle) {
                registry.closeQuietly(s, CloseStatus.SESSION_NOT_RELIABLE);
                continue;
            }
            try {
                s.sendMessage(new PingMessage(ByteBuffer.allocate(0)));
            } catch (Exception e) {
                registry.closeQuietly(s, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
        long cutoff = now - properties.getWs().getReplayWindow().plus(Duration.ofSeconds(5)).toMillis();
        seenIds.values().removeIf(t -> t < cutoff);
    }
}
