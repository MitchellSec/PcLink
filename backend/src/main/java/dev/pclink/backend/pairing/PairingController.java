package dev.pclink.backend.pairing;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.device.DeviceDtos.DeviceDto;
import dev.pclink.backend.pairing.PairingDtos.ConfirmRequest;
import dev.pclink.backend.pairing.PairingDtos.CreateCodeRequest;
import dev.pclink.backend.pairing.PairingDtos.CreateCodeResponse;
import dev.pclink.backend.pairing.PairingDtos.PreviewRequest;
import dev.pclink.backend.pairing.PairingDtos.PreviewResponse;
import dev.pclink.backend.pairing.PairingDtos.StatusResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pairing")
public class PairingController {
    private final PairingService pairing;

    public PairingController(PairingService pairing) {
        this.pairing = pairing;
    }

    @PostMapping("/codes")
    @ResponseStatus(HttpStatus.CREATED)
    public CreateCodeResponse create(@Valid @RequestBody CreateCodeRequest req, HttpServletRequest http) {
        return pairing.create(req, ClientInfo.from(http));
    }

    @GetMapping("/codes/{pairingId}/status")
    public StatusResponse status(@PathVariable UUID pairingId,
                                 @RequestHeader("X-Pairing-Secret") String pollSecret, HttpServletRequest http) {
        return pairing.status(pairingId, pollSecret, ClientInfo.from(http));
    }

    @PostMapping("/preview")
    public PreviewResponse preview(@AuthenticationPrincipal AuthPrincipal principal,
                                   @Valid @RequestBody PreviewRequest req, HttpServletRequest http) {
        return pairing.preview(principal.userId(), req.code(), ClientInfo.from(http));
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceDto confirm(@AuthenticationPrincipal AuthPrincipal principal,
                             @Valid @RequestBody ConfirmRequest req, HttpServletRequest http) {
        return pairing.confirm(principal.userId(), req, ClientInfo.from(http));
    }
}
