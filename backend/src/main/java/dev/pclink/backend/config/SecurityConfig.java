package dev.pclink.backend.config;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.auth.JwtService;
import dev.pclink.backend.auth.PrincipalAuthentication;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.Problems;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper jsonMapper) throws Exception {
        http
            .csrf(csrf -> csrf.disable()) // stateless bearer-token API, no cookies
            .cors(Customizer.withDefaults())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .httpBasic(b -> b.disable())
            .formLogin(f -> f.disable())
            .logout(l -> l.disable())
            .headers(h -> h
                .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .frameOptions(f -> f.deny()))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/auth/register", "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                        "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/password/forgot",
                        "/api/v1/auth/password/reset",
                        "/api/v1/pairing/codes", "/api/v1/connect/preview", "/api/v1/connect/confirm",
                        "/api/v1/devices/auth/challenge", "/api/v1/devices/auth/token").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/pairing/codes/*/status").permitAll()
                .requestMatchers("/ws", "/actuator/health", "/actuator/health/**", "/v3/api-docs", "/v3/api-docs/**",
                        "/error").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/ws/ticket").hasAnyRole("USER", "DEVICE")
                .requestMatchers("/api/v1/agent/**").hasRole("DEVICE")
                .requestMatchers("/api/v1/**").hasRole("USER")
                .anyRequest().denyAll())
            .oauth2ResourceServer(rs -> rs
                .jwt(jwt -> jwt.jwtAuthenticationConverter(principalConverter()))
                .authenticationEntryPoint((req, res, ex) ->
                        writeProblem(res, jsonMapper, HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED,
                                "Authentication required"))
                .accessDeniedHandler((req, res, ex) ->
                        writeProblem(res, jsonMapper, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied")))
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) ->
                        writeProblem(res, jsonMapper, HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED,
                                "Authentication required"))
                .accessDeniedHandler((req, res, ex) ->
                        writeProblem(res, jsonMapper, HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied")));
        return http.build();
    }

    static Converter<Jwt, AbstractAuthenticationToken> principalConverter() {
        return jwt -> {
            UUID subject = UUID.fromString(jwt.getSubject());
            String type = jwt.getClaimAsString(JwtService.CLAIM_TYPE);
            AuthPrincipal principal;
            if (JwtService.TYPE_DEVICE.equals(type)) {
                principal = AuthPrincipal.device(subject, UUID.fromString(jwt.getClaimAsString(JwtService.CLAIM_OWNER)));
            } else {
                principal = AuthPrincipal.user(subject, UUID.fromString(jwt.getClaimAsString(JwtService.CLAIM_SESSION)));
            }
            return new PrincipalAuthentication(principal, jwt);
        };
    }

    private static void writeProblem(HttpServletResponse res, JsonMapper mapper, HttpStatus status, ErrorCode code,
                                     String detail) throws IOException {
        ProblemDetail pd = Problems.of(code, status, detail, null);
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        if (status == HttpStatus.UNAUTHORIZED) {
            res.setHeader("WWW-Authenticate", "Bearer");
        }
        mapper.writeValue(res.getOutputStream(), pd);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(PcLinkProperties properties) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(properties.getCors().getAllowedOrigins());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Client", "X-Pairing-Secret"));
        cfg.setExposedHeaders(List.of("Retry-After"));
        cfg.setAllowCredentials(false);
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        // Argon2id, salt 16 B, hash 32 B, parallelism 1, memory 16 MiB, 2 iterations (OWASP-compatible baseline).
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }
}
