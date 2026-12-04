package dev.pclink.backend.connect;

import dev.pclink.backend.auth.AuthDtos.TokenPair;
import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.connect.ConnectDtos.CodeRequest;
import dev.pclink.backend.connect.ConnectDtos.ConfirmRequest;
import dev.pclink.backend.connect.ConnectDtos.LinkCodeResponse;
import dev.pclink.backend.connect.ConnectDtos.PreviewResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConnectController {
    private final ConnectService connect;

    public ConnectController(ConnectService connect) {
        this.connect = connect;
    }

    @PostMapping("/api/v1/connect/preview")
    public PreviewResponse preview(@Valid @RequestBody CodeRequest req, HttpServletRequest http) {
        return connect.preview(req.code(), ClientInfo.from(http));
    }

    @PostMapping("/api/v1/connect/confirm")
    public TokenPair confirm(@Valid @RequestBody ConfirmRequest req, HttpServletRequest http) {
        return connect.confirm(req, ClientInfo.from(http));
    }

    /** Device token only (SecurityConfig: {@code /api/v1/agent/**} requires ROLE_DEVICE). */
    @PostMapping("/api/v1/agent/link-code")
    @ResponseStatus(HttpStatus.CREATED)
    public LinkCodeResponse linkCode(@AuthenticationPrincipal AuthPrincipal principal) {
        return connect.issueLinkCode(principal.deviceId(), principal.ownerId());
    }
}
