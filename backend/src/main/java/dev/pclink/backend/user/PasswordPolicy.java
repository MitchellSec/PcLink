package dev.pclink.backend.user;

import dev.pclink.backend.common.ApiException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 10–128 chars, not equal to the e-mail, not in the built-in common-password list. */
@Component
public class PasswordPolicy {
    private final Set<String> common = new HashSet<>();

    public PasswordPolicy() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("common-passwords.txt").getInputStream(), StandardCharsets.UTF_8))) {
            r.lines().map(String::trim).filter(s -> !s.isEmpty() && !s.startsWith("#"))
                    .forEach(s -> common.add(s.toLowerCase(Locale.ROOT)));
        } catch (IOException e) {
            throw new IllegalStateException("common-passwords.txt missing", e);
        }
    }

    public void check(String field, String password, String email) {
        if (password == null || password.length() < 10 || password.length() > 128) {
            throw ApiException.validation(field, "Password must be 10 to 128 characters");
        }
        if (email != null && password.equalsIgnoreCase(email)) {
            throw ApiException.validation(field, "Password must not equal the e-mail address");
        }
        if (common.contains(password.toLowerCase(Locale.ROOT))) {
            throw ApiException.validation(field, "Password is too common");
        }
    }
}
