package dev.pclink.backend.auth;

/** A transactional e-mail. {@code link} is kept separately so dev logging can print it. */
public record MailMessage(String to, String subject, String body, String link, Kind kind) {
    public enum Kind { VERIFY_EMAIL, PASSWORD_RESET }
}
