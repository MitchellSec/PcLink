package dev.pclink.backend.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Client address and user agent of the current request. Proxy headers are honoured only through
 * {@code server.forward-headers-strategy}, never parsed here, so a client cannot spoof its IP.
 */
public record ClientInfo(String ip, String userAgent) {
    public static final ClientInfo NONE = new ClientInfo(null, null);

    public static ClientInfo from(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        if (ua != null && ua.length() > 255) {
            ua = ua.substring(0, 255);
        }
        return new ClientInfo(request.getRemoteAddr(), ua);
    }

    public static ClientInfo current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
            return from(sra.getRequest());
        }
        return NONE;
    }

    public String ipOrUnknown() {
        return ip == null ? "unknown" : ip;
    }
}
