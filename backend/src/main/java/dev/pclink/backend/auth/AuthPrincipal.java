package dev.pclink.backend.auth;

import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import java.util.UUID;

/**
 * Authenticated caller. For users {@code id} is the user id and {@code sessionId} the user session (sid);
 * for devices {@code id} is the device id and {@code ownerId} its owner.
 */
public record AuthPrincipal(Kind kind, UUID id, UUID sessionId, UUID ownerId) {
    public enum Kind { USER, DEVICE }

    public static AuthPrincipal user(UUID userId, UUID sessionId) {
        return new AuthPrincipal(Kind.USER, userId, sessionId, userId);
    }

    public static AuthPrincipal device(UUID deviceId, UUID ownerId) {
        return new AuthPrincipal(Kind.DEVICE, deviceId, null, ownerId);
    }

    public boolean isUser() {
        return kind == Kind.USER;
    }

    public boolean isDevice() {
        return kind == Kind.DEVICE;
    }

    public UUID userId() {
        if (!isUser()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "User token required");
        }
        return id;
    }

    public UUID deviceId() {
        if (!isDevice()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Device token required");
        }
        return id;
    }
}
