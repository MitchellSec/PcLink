package dev.pclink.backend.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import dev.pclink.backend.auth.JwtService;
import dev.pclink.backend.auth.UserSessionRepository;
import dev.pclink.backend.device.DeviceCredentialRepository;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
public class JwtConfig {
    static final String DEV_SECRET_MARKER = "dev-only";

    @Bean
    public SecretKey jwtSecretKey(PcLinkProperties properties, Environment env) {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("PCLINK_JWT_SECRET is not set (pclink.jwt.secret). Refusing to start.");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("PCLINK_JWT_SECRET must be at least 32 bytes. Refusing to start.");
        }
        if (env.acceptsProfiles(Profiles.of("prod")) && secret.contains(DEV_SECRET_MARKER)) {
            throw new IllegalStateException("The development JWT secret must not be used in prod.");
        }
        SecretKey key = new SecretKeySpec(bytes, "HmacSHA256");
        Arrays.fill(bytes, (byte) 0);
        return key;
    }

    @Bean
    public JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    public JwtDecoder jwtDecoder(SecretKey key, PcLinkProperties properties, UserSessionRepository sessions,
                                 DeviceCredentialRepository credentials) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> revocation = jwt -> validateNotRevoked(jwt, sessions, credentials);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.getJwt().getIssuer()), revocation));
        return decoder;
    }

    /** Revoked user sessions and removed devices lose access immediately, not after token expiry. */
    static OAuth2TokenValidatorResult validateNotRevoked(Jwt jwt, UserSessionRepository sessions,
                                                         DeviceCredentialRepository credentials) {
        try {
            String type = jwt.getClaimAsString(JwtService.CLAIM_TYPE);
            UUID subject = UUID.fromString(jwt.getSubject());
            if (JwtService.TYPE_USER.equals(type)) {
                UUID sid = UUID.fromString(jwt.getClaimAsString(JwtService.CLAIM_SESSION));
                if (sessions.isActive(sid, subject)) {
                    return OAuth2TokenValidatorResult.success();
                }
            } else if (JwtService.TYPE_DEVICE.equals(type)) {
                if (credentials.existsByDeviceIdAndRevokedAtIsNull(subject)) {
                    return OAuth2TokenValidatorResult.success();
                }
            }
        } catch (RuntimeException ignored) {
            // malformed claims fall through to failure
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Token revoked or invalid", null));
    }
}
