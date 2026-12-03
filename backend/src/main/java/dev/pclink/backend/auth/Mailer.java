package dev.pclink.backend.auth;

public interface Mailer {
    void send(MailMessage message);
}
