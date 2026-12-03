package dev.pclink.backend.ws;

import dev.pclink.backend.auth.AuthPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WsTicketController {
    private final WsTicketService tickets;

    public WsTicketController(WsTicketService tickets) {
        this.tickets = tickets;
    }

    @PostMapping("/api/v1/ws/ticket")
    public WsTicketService.Ticket ticket(@AuthenticationPrincipal AuthPrincipal principal) {
        return tickets.issue(principal);
    }
}
