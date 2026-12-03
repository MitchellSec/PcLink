package dev.pclink.backend.ws;

import dev.pclink.backend.common.Json;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Builds protocol v1 envelopes: {v, id, type, ts, sessionId?, deviceId?, payload}. */
@Component
public class WsMessages {
    public static final int PROTOCOL_VERSION = 1;
    private final Clock clock;

    public WsMessages(Clock clock) {
        this.clock = clock;
    }

    public String envelope(String type, UUID sessionId, UUID deviceId, Object payload) {
        ObjectNode env = Json.object();
        env.put("v", PROTOCOL_VERSION);
        env.put("id", UUID.randomUUID().toString());
        env.put("type", type);
        env.put("ts", clock.instant().truncatedTo(ChronoUnit.MILLIS).toString());
        if (sessionId != null) {
            env.put("sessionId", sessionId.toString());
        }
        if (deviceId != null) {
            env.put("deviceId", deviceId.toString());
        }
        JsonNode p = payload == null ? Json.object()
                : payload instanceof JsonNode node ? node : Json.mapper().valueToTree(payload);
        env.set("payload", p);
        return Json.write(env);
    }

    public String error(String code, String message, String refId) {
        ObjectNode p = Json.object();
        p.put("code", code);
        p.put("message", message);
        if (refId != null) {
            p.put("refId", refId);
        }
        return envelope("error", null, null, p);
    }
}
