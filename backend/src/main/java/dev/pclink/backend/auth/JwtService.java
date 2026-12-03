package dev.pclink.backend.auth;

import dev.pclink.backend.config.PcLinkProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Issues HS256 access tokens: {@code typ=user} (sub=userId, sid) and {@code typ=device} (sub=deviceId). */
@Service
public class JwtService {
    public static final String CLAIM_TYPE = "typ";
    public static final String CLAIM_SESSION = "sid";
    public static final String CLAIM_OWNER = "own";
    public static final String TYPE_USER = "user";
    public static final String TYPE_DEVICE = "device";

    public record IssuedToken(String token, Instant expiresAt) {
    }

    private final JwtEncoder encoder;
    private final PcLinkProperties properties;
    private final Clock clock;

    public JwtService(JwtEncoder encoder, PcLinkProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedToken issueUserToken(UUID userId, UUID sessionId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant exp = now.plus(properties.getJwt().getAccessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.getJwt().getIssuer())
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim(CLAIM_TYPE, TYPE_USER)
                .claim(CLAIM_SESSION, sessionId.toString())
                .build();
        return new IssuedToken(encode(claims), exp);
    }

    public IssuedToken issueDeviceToken(UUID deviceId, UUID ownerId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant exp = now.plus(properties.getJwt().getDeviceTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.getJwt().getIssuer())
                .subject(deviceId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim(CLAIM_TYPE, TYPE_DEVICE)
                .claim(CLAIM_OWNER, ownerId.toString())
                .build();
        return new IssuedToken(encode(claims), exp);
    }

    private String encode(JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
