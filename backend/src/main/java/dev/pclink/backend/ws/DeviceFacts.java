package dev.pclink.backend.ws;

import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a connected PC says about itself in {@code device.state} (0.9.9): lock screen, LAN addresses and Tailscale.
 * Parsed defensively: anything malformed is dropped, never trusted for more than display and finding the PC again.
 */
public record DeviceFacts(boolean locked, List<String> addresses, Tailscale tailscale) {
    public static final DeviceFacts NONE = new DeviceFacts(false, List.of(), null);
    static final int MAX_ADDRESSES = 8;
    private static final Pattern IPV4 = Pattern.compile("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Set<String> STATES = Set.of("RUNNING", "STOPPED", "NEEDS_LOGIN", "NOT_INSTALLED");

    public record Tailscale(String state, String ip, String account, String tailnet) {
    }

    public static DeviceFacts parse(JsonNode payload) {
        boolean locked = payload.path("locked").asBoolean(false);
        List<String> addresses = new ArrayList<>();
        for (JsonNode a : payload.path("addresses")) {
            if (a.isString() && IPV4.matcher(a.asString()).matches() && addresses.size() < MAX_ADDRESSES) {
                addresses.add(a.asString());
            }
        }
        Tailscale ts = null;
        JsonNode t = payload.path("tailscale");
        if (t.isObject() && STATES.contains(t.path("state").asString())) {
            String ip = t.path("ip").isString() ? t.path("ip").asString() : null;
            // 0.9.11: the Tailscale account and tailnet are never kept or shown (privacy), even from 0.9.9 agents.
            ts = new Tailscale(t.path("state").asString(), ip != null && IPV4.matcher(ip).matches() ? ip : null, null, null);
        }
        return new DeviceFacts(locked, List.copyOf(addresses), ts);
    }

    private static String text(JsonNode n, int max) {
        if (!n.isString() || n.asString().isBlank()) {
            return null;
        }
        String s = n.asString().strip();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
