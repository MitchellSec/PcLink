package dev.pclink.backend.device;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.device.DeviceDtos.ChallengeRequest;
import dev.pclink.backend.device.DeviceDtos.ChallengeResponse;
import dev.pclink.backend.device.DeviceDtos.DeviceDto;
import dev.pclink.backend.device.DeviceDtos.PermissionsRequest;
import dev.pclink.backend.device.DeviceDtos.RenameRequest;
import dev.pclink.backend.device.DeviceDtos.TokenRequest;
import dev.pclink.backend.device.DeviceDtos.TokenResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {
    private final DeviceService devices;
    private final DeviceAuthService deviceAuth;

    public DeviceController(DeviceService devices, DeviceAuthService deviceAuth) {
        this.devices = devices;
        this.deviceAuth = deviceAuth;
    }

    @PostMapping("/auth/challenge")
    public ChallengeResponse challenge(@Valid @RequestBody ChallengeRequest req, HttpServletRequest http) {
        return deviceAuth.challenge(req.deviceId(), ClientInfo.from(http));
    }

    @PostMapping("/auth/token")
    public TokenResponse token(@Valid @RequestBody TokenRequest req, HttpServletRequest http) {
        return deviceAuth.token(req, ClientInfo.from(http));
    }

    @GetMapping
    public List<DeviceDto> list(@AuthenticationPrincipal AuthPrincipal p) {
        return devices.list(p.userId());
    }

    @GetMapping("/{id}")
    public DeviceDto get(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id) {
        return devices.get(p.userId(), id);
    }

    @PatchMapping("/{id}")
    public DeviceDto rename(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                            @Valid @RequestBody RenameRequest req) {
        return devices.rename(p.userId(), id, req.name());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id) {
        devices.delete(p.userId(), id);
    }

    @PutMapping("/{id}/permissions")
    public DeviceDto permissions(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                                 @Valid @RequestBody PermissionsRequest req) {
        return devices.setPermissions(p.userId(), id, req.permissions(), req.unattended());
    }
}
