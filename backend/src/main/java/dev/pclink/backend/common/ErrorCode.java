package dev.pclink.backend.common;

import org.springframework.http.HttpStatus;

/** Stable error codes from PROTOCOL.md, with their default HTTP status. */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
    FORBIDDEN(HttpStatus.FORBIDDEN),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    CONFLICT(HttpStatus.CONFLICT),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED),
    TOKEN_REUSED(HttpStatus.UNAUTHORIZED),
    PAIRING_CODE_INVALID(HttpStatus.BAD_REQUEST),
    PAIRING_CODE_EXPIRED(HttpStatus.GONE),
    PAIRING_LOCKED(HttpStatus.LOCKED),
    DEVICE_OFFLINE(HttpStatus.CONFLICT),
    DEVICE_PAUSED(HttpStatus.CONFLICT),
    SESSION_ENDED(HttpStatus.GONE),
    VIDEO_UNAVAILABLE(HttpStatus.CONFLICT),
    AUDIO_UNAVAILABLE(HttpStatus.CONFLICT),
    PERMISSION_DENIED(HttpStatus.FORBIDDEN),
    REPLAY_DETECTED(HttpStatus.CONFLICT),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    INTERNAL(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
