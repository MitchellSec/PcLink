package dev.pclink.backend.user;

import java.time.Instant;
import java.util.UUID;

public record UserDto(UUID id, String email, String displayName, boolean emailVerified, String locale,
                      Instant createdAt) {
    public static UserDto from(User u) {
        return new UserDto(u.getId(), u.getEmail(), u.getDisplayName(), u.isEmailVerified(), u.getLocale(),
                u.getCreatedAt());
    }
}
