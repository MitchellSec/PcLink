package dev.pclink.backend.command;

import dev.pclink.backend.auth.AuthPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices/{deviceId}/commands")
public class CommandController {
    private final CommandService commands;

    public CommandController(CommandService commands) {
        this.commands = commands;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CommandDtos.CommandDto create(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                         @Valid @RequestBody CommandDtos.CreateCommand req) {
        return commands.create(p.userId(), deviceId, req);
    }

    @GetMapping("/{commandId}")
    public CommandDtos.CommandDto get(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                      @PathVariable UUID commandId) {
        return commands.get(p.userId(), deviceId, commandId);
    }

    @PostMapping("/{commandId}/cancel")
    public CommandDtos.CommandDto cancel(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID deviceId,
                                         @PathVariable UUID commandId) {
        return commands.cancel(p.userId(), deviceId, commandId);
    }
}
