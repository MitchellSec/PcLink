package dev.pclink.backend.audit;

import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.common.Json;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes security events to audit_logs in their own transaction, so a failed request (rolled back) still
 * leaves its trace. Never pass secrets, tokens, passwords or key material in {@code details}.
 */
@Service
public class AuditService {
    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository repository;
    private final Clock clock;

    public AuditService(AuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuditEvent event, UUID userId, UUID deviceId, Map<String, ?> details) {
        ClientInfo client = ClientInfo.current();
        String json = details == null || details.isEmpty() ? null : Json.write(details);
        if (json != null && json.length() > 2048) {
            json = json.substring(0, 2048);
        }
        try {
            repository.save(new AuditLog(userId, deviceId, event.name(), client.ip(), client.userAgent(), json,
                    clock.instant()));
        } catch (RuntimeException e) {
            log.warn("Failed to write audit event {}", event, e);
        }
    }

    public void record(AuditEvent event, UUID userId) {
        record(event, userId, null, null);
    }
}
