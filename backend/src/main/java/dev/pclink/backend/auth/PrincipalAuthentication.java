package dev.pclink.backend.auth;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

public class PrincipalAuthentication extends AbstractAuthenticationToken {
    private final AuthPrincipal principal;
    private final Jwt jwt;

    public PrincipalAuthentication(AuthPrincipal principal, Jwt jwt) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + principal.kind().name())));
        this.principal = principal;
        this.jwt = jwt;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return jwt;
    }

    @Override
    public AuthPrincipal getPrincipal() {
        return principal;
    }
}
