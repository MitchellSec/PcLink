package dev.pclink.backend.ws;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Convenience facade for server-initiated messages. */
@Component
public class WsNotifier {
    private final WsRegistry registry;
    private final WsMessages messages;
    private final Clock clock;

    public WsNotifier(WsRegistry registry, WsMessages messages, Clock clock) {
        this.registry = registry;
        this.messages = messages;
        this.clock = clock;
    }

    public WsRegistry registry() {
        return registry;
    }

    public WsMessages messages() {
        return messages;
    }

    /** security.event {event, at} — NEW_LOGIN | SESSION_REVOKED | DEVICE_PAIRED | DEVICE_REMOVED. */
    public void securityEvent(UUID userId, String event) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("at", clock.instant().toString());
        registry.sendToUser(userId, messages.envelope("security.event", null, null, payload));
    }

    public int toUser(UUID userId, String type, UUID sessionId, UUID deviceId, Object payload) {
        return registry.sendToUser(userId, messages.envelope(type, sessionId, deviceId, payload));
    }

    public int toUserSession(UUID userId, UUID userSessionId, String type, UUID sessionId, UUID deviceId,
                             Object payload) {
        return registry.sendToUserSession(userId, userSessionId, messages.envelope(type, sessionId, deviceId, payload));
    }

    public boolean toDevice(UUID deviceId, String type, UUID sessionId, Object payload) {
        return registry.sendToDevice(deviceId, messages.envelope(type, sessionId, deviceId, payload));
    }
}
