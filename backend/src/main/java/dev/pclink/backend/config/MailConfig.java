package dev.pclink.backend.config;

import dev.pclink.backend.auth.LoggingMailer;
import dev.pclink.backend.auth.Mailer;
import dev.pclink.backend.auth.SmtpMailer;
import java.util.Properties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.annotation.EnableAsync;

@Configuration(proxyBeanMethods = false)
@EnableAsync
public class MailConfig {
    @Bean
    public Mailer mailer(PcLinkProperties properties, Environment env) {
        PcLinkProperties.Mail mail = properties.getMail();
        if (mail.getHost() == null || mail.getHost().isBlank()) {
            boolean dev = env.acceptsProfiles(Profiles.of("dev"));
            return new LoggingMailer(dev && mail.isLogLinks());
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(mail.getHost());
        sender.setPort(mail.getPort());
        sender.setUsername(blankToNull(mail.getUsername()));
        sender.setPassword(blankToNull(mail.getPassword()));
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", String.valueOf(mail.getUsername() != null && !mail.getUsername().isBlank()));
        props.put("mail.smtp.starttls.enable", String.valueOf(mail.isStarttls()));
        props.put("mail.smtp.starttls.required", String.valueOf(mail.isStarttls()));
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "10000");
        props.put("mail.smtp.writetimeout", "10000");
        return new SmtpMailer(sender, mail.getFrom());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
