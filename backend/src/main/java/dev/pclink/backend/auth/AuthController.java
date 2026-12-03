package dev.pclink.backend.auth;

import dev.pclink.backend.auth.AuthDtos.EmailRequest;
import dev.pclink.backend.auth.AuthDtos.LoginRequest;
import dev.pclink.backend.auth.AuthDtos.LogoutRequest;
import dev.pclink.backend.auth.AuthDtos.RefreshRequest;
import dev.pclink.backend.auth.AuthDtos.RegisterRequest;
import dev.pclink.backend.auth.AuthDtos.RegisterResponse;
import dev.pclink.backend.auth.AuthDtos.ResetPasswordRequest;
import dev.pclink.backend.auth.AuthDtos.TokenPair;
import dev.pclink.backend.auth.AuthDtos.TokenRequest;
import dev.pclink.backend.common.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        return new RegisterResponse(auth.register(req, ClientInfo.from(http)));
    }

    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@Valid @RequestBody TokenRequest req, HttpServletRequest http) {
        auth.verifyEmail(req.token(), ClientInfo.from(http));
    }

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resend(@Valid @RequestBody EmailRequest req, HttpServletRequest http) {
        auth.resendVerification(req.email(), ClientInfo.from(http));
    }

    @PostMapping("/login")
    public TokenPair login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return auth.login(req, ClientInfo.from(http));
    }

    @PostMapping("/refresh")
    public TokenPair refresh(@Valid @RequestBody RefreshRequest req, HttpServletRequest http) {
        return auth.refresh(req.refreshToken(), ClientInfo.from(http));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal AuthPrincipal principal,
                       @Valid @RequestBody(required = false) LogoutRequest req) {
        auth.logout(principal, req == null ? null : req.refreshToken());
    }

    @PostMapping("/password/forgot")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forgot(@Valid @RequestBody EmailRequest req, HttpServletRequest http) {
        auth.forgotPassword(req.email(), ClientInfo.from(http));
    }

    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody ResetPasswordRequest req, HttpServletRequest http) {
        auth.resetPassword(req.token(), req.newPassword(), ClientInfo.from(http));
    }
}
