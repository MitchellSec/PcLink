package dev.pclink.backend.telemetry;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.telemetry.TelemetryService.TelemetrySummary;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices/{id}/telemetry")
public class TelemetryController {
    private final TelemetryService telemetry;

    public TelemetryController(TelemetryService telemetry) {
        this.telemetry = telemetry;
    }

    @GetMapping("/latest")
    public ResponseEntity<String> latest(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(telemetry.latest(p.userId(), id));
    }

    @GetMapping("/history")
    public List<TelemetrySummary> history(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id,
                                          @RequestParam(required = false) Integer hours) {
        return telemetry.history(p.userId(), id, hours);
    }
}
