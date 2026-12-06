package dev.pclink.backend.ws;

import dev.pclink.backend.auth.AuthPrincipal;
import java.io.IOException;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * In-memory registry of live WebSocket connections (single backend instance). Devices have at most one
 * connection (a new one replaces the old); users may have several (one per logged-in client).
 */
@Component
public class WsRegistry {
    private static final Logger log = LoggerFactory.getLogger(WsRegistry.class);
    public static final String ATTR_PRINCIPAL = "pclink.principal";
    public static final String ATTR_LAST_PONG = "pclink.lastPong";

    private final Map<String, WebSocketSession> byId = new ConcurrentHashMap<>();
    private final Map<UUID, WebSocketSession> devices = new ConcurrentHashMap<>();
    private final Map<UUID, Set<WebSocketSession>> users = new ConcurrentHashMap<>();
    /** deviceId -> ws session ids of users subscribed to live telemetry. */
    private final Map<UUID, Set<String>> telemetrySubscribers = new ConcurrentHashMap<>();
    /** Devices whose person at the PC paused remote access (live connection only; PROTOCOL.md device.state). */
    private final Set<UUID> paused = ConcurrentHashMap.newKeySet();
    /** Lock state, addresses and Tailscale of each connected PC (live connection only; PROTOCOL.md device.state 0.9.9). */
    private final Map<UUID, DeviceFacts> facts = new ConcurrentHashMap<>();
    private final Clock clock;

    public WsRegistry(Clock clock) {
        this.clock = clock;
    }

    public static AuthPrincipal principalOf(WebSocketSession session) {
        return (AuthPrincipal) session.getAttributes().get(ATTR_PRINCIPAL);
    }

    /** Registers a connection; returns the thread-safe decorated session and the replaced one (if any). */
    public WebSocketSession register(WebSocketSession raw, int sendBufferBytes) {
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, 10_000, sendBufferBytes,
                ConcurrentWebSocketSessionDecorator.OverflowStrategy.TERMINATE);
        session.getAttributes().put(ATTR_LAST_PONG, clock.millis());
        byId.put(raw.getId(), session);
        AuthPrincipal p = principalOf(raw);
        if (p.isDevice()) {
            paused.remove(p.id()); // a new connection starts unpaused until the agent sends device.state
            facts.remove(p.id());
            WebSocketSession old = devices.put(p.id(), session);
            if (old != null && !old.getId().equals(session.getId())) {
                byId.remove(old.getId());
                closeQuietly(old, new CloseStatus(4001, "Replaced by a newer connection"));
            }
        } else {
            users.computeIfAbsent(p.id(), k -> ConcurrentHashMap.newKeySet()).add(session);
        }
        return session;
    }

    public WebSocketSession get(String wsId) {
        return byId.get(wsId);
    }

    /** @return true when the removed session was the device's current connection. */
    public boolean unregister(WebSocketSession raw) {
        WebSocketSession session = byId.remove(raw.getId());
        AuthPrincipal p = principalOf(raw);
        if (p == null) {
            return false;
        }
        if (p.isDevice()) {
            boolean current = session != null && devices.remove(p.id(), session);
            if (current) {
                paused.remove(p.id());
                facts.remove(p.id());
            }
            return current;
        }
        Set<WebSocketSession> set = users.get(p.id());
        if (set != null) {
            set.removeIf(s -> s.getId().equals(raw.getId()));
            if (set.isEmpty()) {
                users.remove(p.id(), set);
            }
        }
        return false;
    }

    public boolean isDeviceOnline(UUID deviceId) {
        WebSocketSession s = devices.get(deviceId);
        return s != null && s.isOpen();
    }

    /** User sessions (sid) of this user that have an open WebSocket right now. */
    public Set<UUID> onlineUserSessions(UUID userId) {
        Set<UUID> result = new java.util.HashSet<>();
        for (WebSocketSession s : users.getOrDefault(userId, Set.of())) {
            AuthPrincipal p = principalOf(s);
            if (s.isOpen() && p != null && p.sessionId() != null) {
                result.add(p.sessionId());
            }
        }
        return result;
    }

    /** User sessions (sid) currently subscribed to this device's telemetry. */
    public Set<UUID> watchingUserSessions(UUID deviceId) {
        Set<UUID> result = new java.util.HashSet<>();
        for (String wsId : telemetrySubscribers.getOrDefault(deviceId, Set.of())) {
            WebSocketSession s = byId.get(wsId);
            AuthPrincipal p = s == null ? null : principalOf(s);
            if (p != null && !p.isDevice() && p.sessionId() != null) {
                result.add(p.sessionId());
            }
        }
        return result;
    }

    /** @return true when the paused flag changed. */
    public boolean setPaused(UUID deviceId, boolean value) {
        return value ? paused.add(deviceId) : paused.remove(deviceId);
    }

    /** Stores what the PC said about itself; true when {@code locked} changed. */
    public boolean setFacts(UUID deviceId, DeviceFacts value) {
        DeviceFacts old = facts.put(deviceId, value);
        return (old != null && old.locked()) != value.locked();
    }

    /** What the connected PC said about itself, or {@link DeviceFacts#NONE} when offline / not said yet. */
    public DeviceFacts facts(UUID deviceId) {
        DeviceFacts f = facts.get(deviceId);
        return f != null && isDeviceOnline(deviceId) ? f : DeviceFacts.NONE;
    }

    /** Paused and online (an offline PC is never reported as paused). */
    public boolean isPaused(UUID deviceId) {
        return paused.contains(deviceId) && isDeviceOnline(deviceId);
    }

    public boolean sendToDevice(UUID deviceId, String text) {
        WebSocketSession s = devices.get(deviceId);
        return s != null && send(s, text);
    }

    public int sendToUser(UUID userId, String text) {
        int sent = 0;
        for (WebSocketSession s : users.getOrDefault(userId, Set.of())) {
            if (send(s, text)) {
                sent++;
            }
        }
        return sent;
    }

    /** Sends to the connections of one user session (sid); falls back to all of the user's connections. */
    public int sendToUserSession(UUID userId, UUID userSessionId, String text) {
        if (userSessionId != null) {
            int sent = 0;
            for (WebSocketSession s : users.getOrDefault(userId, Set.of())) {
                if (userSessionId.equals(principalOf(s).sessionId()) && send(s, text)) {
                    sent++;
                }
            }
            if (sent > 0) {
                return sent;
            }
        }
        return sendToUser(userId, text);
    }

    public boolean send(WebSocketSession s, String text) {
        if (!s.isOpen()) {
            return false;
        }
        try {
            s.sendMessage(new TextMessage(text));
            return true;
        } catch (IOException | RuntimeException e) {
            log.debug("WS send failed on {}: {}", s.getId(), e.getMessage());
            return false;
        }
    }

    public void closeUserSession(UUID userId, UUID userSessionId, CloseStatus status) {
        for (WebSocketSession s : List.copyOf(users.getOrDefault(userId, Set.of()))) {
            if (userSessionId.equals(principalOf(s).sessionId())) {
                closeQuietly(s, status);
            }
        }
    }

    public void closeAllForUser(UUID userId, CloseStatus status) {
        for (WebSocketSession s : List.copyOf(users.getOrDefault(userId, Set.of()))) {
            closeQuietly(s, status);
        }
    }

    public void closeDevice(UUID deviceId, CloseStatus status) {
        WebSocketSession s = devices.get(deviceId);
        if (s != null) {
            closeQuietly(s, status);
        }
    }

    public Collection<WebSocketSession> all() {
        return byId.values();
    }

    public void closeQuietly(WebSocketSession s, CloseStatus status) {
        try {
            if (s.isOpen()) {
                s.close(status);
            }
        } catch (IOException | RuntimeException e) {
            log.debug("WS close failed: {}", e.getMessage());
        }
    }

    // ---- telemetry subscriptions -------------------------------------------------------------------------

    /** @return true if this is the first subscriber for the device. */
    public boolean addSubscriber(UUID deviceId, String wsId) {
        Set<String> set = telemetrySubscribers.computeIfAbsent(deviceId, k -> ConcurrentHashMap.newKeySet());
        boolean wasEmpty = set.isEmpty();
        return set.add(wsId) && wasEmpty;
    }

    /** @return true if the device has no subscribers left. */
    public boolean removeSubscriber(UUID deviceId, String wsId) {
        Set<String> set = telemetrySubscribers.get(deviceId);
        if (set == null || !set.remove(wsId)) {
            return false;
        }
        if (set.isEmpty()) {
            telemetrySubscribers.remove(deviceId, set);
            return true;
        }
        return false;
    }

    /** Removes a connection from all subscriptions; returns device ids that now have no subscribers. */
    public List<UUID> removeSubscriber(String wsId) {
        List<UUID> emptied = new java.util.ArrayList<>();
        for (UUID deviceId : List.copyOf(telemetrySubscribers.keySet())) {
            if (removeSubscriber(deviceId, wsId)) {
                emptied.add(deviceId);
            }
        }
        return emptied;
    }

    public boolean hasSubscribers(UUID deviceId) {
        Set<String> set = telemetrySubscribers.get(deviceId);
        return set != null && !set.isEmpty();
    }

    public int fanOutTelemetry(UUID deviceId, String text) {
        int sent = 0;
        for (String wsId : telemetrySubscribers.getOrDefault(deviceId, Set.of())) {
            WebSocketSession s = byId.get(wsId);
            if (s != null && send(s, text)) {
                sent++;
            }
        }
        return sent;
    }
}
