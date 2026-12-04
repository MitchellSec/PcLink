package dev.pclink.backend.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** All {@code pclink.*} settings. Secrets come from environment variables, never from committed files. */
@ConfigurationProperties(prefix = "pclink")
public class PcLinkProperties {
    private final Jwt jwt = new Jwt();
    private final Auth auth = new Auth();
    private final Mail mail = new Mail();
    private final Turn turn = new Turn();
    private final Cors cors = new Cors();
    private final Fcm fcm = new Fcm();
    private final Retention retention = new Retention();
    private final Ws ws = new Ws();
    private final Map<String, RateLimit> rateLimits = new LinkedHashMap<>();

    public PcLinkProperties() {
        rateLimits.put("login-ip", new RateLimit(10, Duration.ofMinutes(1)));
        rateLimits.put("login-email", new RateLimit(5, Duration.ofMinutes(1)));
        rateLimits.put("register-ip", new RateLimit(5, Duration.ofMinutes(10)));
        rateLimits.put("refresh-ip", new RateLimit(60, Duration.ofMinutes(1)));
        rateLimits.put("forgot-ip", new RateLimit(5, Duration.ofMinutes(15)));
        rateLimits.put("forgot-email", new RateLimit(3, Duration.ofMinutes(15)));
        rateLimits.put("verify-ip", new RateLimit(20, Duration.ofMinutes(10)));
        rateLimits.put("pairing-create-ip", new RateLimit(10, Duration.ofMinutes(10)));
        rateLimits.put("pairing-status-ip", new RateLimit(120, Duration.ofMinutes(1)));
        rateLimits.put("pairing-preview-user", new RateLimit(10, Duration.ofMinutes(1)));
        rateLimits.put("pairing-preview-ip", new RateLimit(20, Duration.ofMinutes(1)));
        rateLimits.put("pairing-confirm-user", new RateLimit(10, Duration.ofMinutes(1)));
        rateLimits.put("pairing-confirm-ip", new RateLimit(20, Duration.ofMinutes(1)));
        rateLimits.put("pairing-fail-user", new RateLimit(5, Duration.ofMinutes(15)));
        rateLimits.put("device-auth-ip", new RateLimit(30, Duration.ofMinutes(1)));
        rateLimits.put("device-auth-device", new RateLimit(10, Duration.ofMinutes(1)));
        rateLimits.put("connect-ip", new RateLimit(30, Duration.ofMinutes(1)));
        rateLimits.put("connect-fail-ip", new RateLimit(10, Duration.ofMinutes(15)));
        rateLimits.put("link-code-device", new RateLimit(20, Duration.ofMinutes(10)));
        rateLimits.put("ws-ticket", new RateLimit(30, Duration.ofMinutes(1)));
        rateLimits.put("commands-user", new RateLimit(60, Duration.ofMinutes(1)));
    }

    public Jwt getJwt() { return jwt; }
    public Auth getAuth() { return auth; }
    public Mail getMail() { return mail; }
    public Turn getTurn() { return turn; }
    public Cors getCors() { return cors; }
    public Fcm getFcm() { return fcm; }
    public Retention getRetention() { return retention; }
    public Ws getWs() { return ws; }
    public Map<String, RateLimit> getRateLimits() { return rateLimits; }

    public static class Jwt {
        /** HS256 secret, at least 32 bytes. Env: PCLINK_JWT_SECRET. */
        private String secret;
        private String issuer = "pclink";
        private Duration accessTokenTtl = Duration.ofMinutes(15);
        private Duration deviceTokenTtl = Duration.ofMinutes(15);
        private Duration refreshTokenTtl = Duration.ofDays(30);

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public String getIssuer() { return issuer; }
        public void setIssuer(String issuer) { this.issuer = issuer; }
        public Duration getAccessTokenTtl() { return accessTokenTtl; }
        public void setAccessTokenTtl(Duration v) { this.accessTokenTtl = v; }
        public Duration getDeviceTokenTtl() { return deviceTokenTtl; }
        public void setDeviceTokenTtl(Duration v) { this.deviceTokenTtl = v; }
        public Duration getRefreshTokenTtl() { return refreshTokenTtl; }
        public void setRefreshTokenTtl(Duration v) { this.refreshTokenTtl = v; }
    }

    public static class Auth {
        private boolean requireEmailVerification = true;
        /** {@code open} (default) or {@code first-user-only}: a personal server that accepts only its owner. */
        private String registration = "open";
        private Duration verificationTokenTtl = Duration.ofHours(24);

        public String getRegistration() { return registration; }
        public void setRegistration(String v) { this.registration = v; }
        public boolean isFirstUserOnly() { return "first-user-only".equalsIgnoreCase(registration); }
        private Duration resetTokenTtl = Duration.ofHours(1);

        public boolean isRequireEmailVerification() { return requireEmailVerification; }
        public void setRequireEmailVerification(boolean v) { this.requireEmailVerification = v; }
        public Duration getVerificationTokenTtl() { return verificationTokenTtl; }
        public void setVerificationTokenTtl(Duration v) { this.verificationTokenTtl = v; }
        public Duration getResetTokenTtl() { return resetTokenTtl; }
        public void setResetTokenTtl(Duration v) { this.resetTokenTtl = v; }
    }

    public static class Mail {
        private String host;
        private int port = 587;
        private String username;
        private String password;
        private String from = "PC Link <no-reply@pclink.dev>";
        private boolean starttls = true;
        /** Base URL of the page that handles /verify-email and /reset-password links. */
        private String linkBaseUrl = "http://localhost:5173";
        /** Log verification/reset links at INFO when no SMTP host is configured (dev profile only). */
        private boolean logLinks = false;

        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getFrom() { return from; }
        public void setFrom(String from) { this.from = from; }
        public boolean isStarttls() { return starttls; }
        public void setStarttls(boolean starttls) { this.starttls = starttls; }
        public String getLinkBaseUrl() { return linkBaseUrl; }
        public void setLinkBaseUrl(String linkBaseUrl) { this.linkBaseUrl = linkBaseUrl; }
        public boolean isLogLinks() { return logLinks; }
        public void setLogLinks(boolean logLinks) { this.logLinks = logLinks; }
    }

    public static class Turn {
        /** coturn static-auth-secret (use-auth-secret). Env: PCLINK_TURN_SECRET. */
        private String secret;
        private List<String> urls = new ArrayList<>();
        private Duration ttl = Duration.ofHours(1);

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public List<String> getUrls() { return urls; }
        public void setUrls(List<String> urls) { this.urls = urls; }
        public Duration getTtl() { return ttl; }
        public void setTtl(Duration ttl) { this.ttl = ttl; }
    }

    public static class Cors {
        private List<String> allowedOrigins = new ArrayList<>();

        public List<String> getAllowedOrigins() { return allowedOrigins; }
        public void setAllowedOrigins(List<String> v) { this.allowedOrigins = v; }
    }

    public static class Fcm {
        /** Path to a Firebase service-account JSON. Env: PCLINK_FCM_CREDENTIALS. */
        private String credentials;

        public String getCredentials() { return credentials; }
        public void setCredentials(String credentials) { this.credentials = credentials; }
    }

    public static class Retention {
        private Duration auditLogs = Duration.ofDays(90);
        private Duration telemetry = Duration.ofDays(7);
        private Duration pairingCodes = Duration.ofDays(1);
        private Duration revokedSessions = Duration.ofDays(30);
        private Duration commands = Duration.ofDays(30);
        private Duration endedRemoteSessions = Duration.ofDays(30);

        public Duration getAuditLogs() { return auditLogs; }
        public void setAuditLogs(Duration v) { this.auditLogs = v; }
        public Duration getTelemetry() { return telemetry; }
        public void setTelemetry(Duration v) { this.telemetry = v; }
        public Duration getPairingCodes() { return pairingCodes; }
        public void setPairingCodes(Duration v) { this.pairingCodes = v; }
        public Duration getRevokedSessions() { return revokedSessions; }
        public void setRevokedSessions(Duration v) { this.revokedSessions = v; }
        public Duration getCommands() { return commands; }
        public void setCommands(Duration v) { this.commands = v; }
        public Duration getEndedRemoteSessions() { return endedRemoteSessions; }
        public void setEndedRemoteSessions(Duration v) { this.endedRemoteSessions = v; }
    }

    public static class Ws {
        private Duration ticketTtl = Duration.ofSeconds(30);
        private Duration pingInterval = Duration.ofSeconds(25);
        private Duration idleTimeout = Duration.ofSeconds(80);
        private int maxMessageBytes = 64 * 1024;
        private Duration replayWindow = Duration.ofMinutes(5);
        private Duration maxClockSkew = Duration.ofMinutes(2);

        public Duration getTicketTtl() { return ticketTtl; }
        public void setTicketTtl(Duration v) { this.ticketTtl = v; }
        public Duration getPingInterval() { return pingInterval; }
        public void setPingInterval(Duration v) { this.pingInterval = v; }
        public Duration getIdleTimeout() { return idleTimeout; }
        public void setIdleTimeout(Duration v) { this.idleTimeout = v; }
        public int getMaxMessageBytes() { return maxMessageBytes; }
        public void setMaxMessageBytes(int v) { this.maxMessageBytes = v; }
        public Duration getReplayWindow() { return replayWindow; }
        public void setReplayWindow(Duration v) { this.replayWindow = v; }
        public Duration getMaxClockSkew() { return maxClockSkew; }
        public void setMaxClockSkew(Duration v) { this.maxClockSkew = v; }
    }

    public static class RateLimit {
        private int capacity;
        private Duration period;

        public RateLimit() {
        }

        public RateLimit(int capacity, Duration period) {
            this.capacity = capacity;
            this.period = period;
        }

        public int getCapacity() { return capacity; }
        public void setCapacity(int capacity) { this.capacity = capacity; }
        public Duration getPeriod() { return period; }
        public void setPeriod(Duration period) { this.period = period; }
    }
}
