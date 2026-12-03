package dev.pclink.backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Used when no SMTP host is configured. In the dev profile ({@code pclink.mail.log-links=true}) the
 * verification/reset link is logged at INFO so a developer can complete the flow; otherwise only a warning
 * without the link is logged.
 */
public class LoggingMailer implements Mailer {
    private static final Logger log = LoggerFactory.getLogger(LoggingMailer.class);
    private final boolean logLinks;

    public LoggingMailer(boolean logLinks) {
        this.logLinks = logLinks;
    }

    @Override
    public void send(MailMessage message) {
        if (logLinks) {
            log.info("[dev mail] {} for {}: {}", message.kind(), message.to(), message.link());
        } else {
            log.warn("No SMTP server configured (PCLINK_MAIL_HOST); {} mail was not sent", message.kind());
        }
    }
}
