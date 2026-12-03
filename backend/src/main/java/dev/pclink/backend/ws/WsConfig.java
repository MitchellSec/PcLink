package dev.pclink.backend.ws;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.config.PcLinkProperties;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class WsConfig implements WebSocketConfigurer {
    private final WsHandler handler;
    private final WsTicketService tickets;

    public WsConfig(WsHandler handler, WsTicketService tickets) {
        this.handler = handler;
        this.tickets = tickets;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Any origin: authentication is the single-use ticket (never a cookie), so cross-site hijacking has
        // nothing to ride on. Native clients (agent, Android) send no Origin header at all.
        registry.addHandler(handler, "/ws").addInterceptors(new TicketInterceptor(tickets))
                .setAllowedOriginPatterns("*");
    }

    @Bean
    public ServletServerContainerFactoryBean webSocketContainer(PcLinkProperties properties) {
        ServletServerContainerFactoryBean c = new ServletServerContainerFactoryBean();
        c.setMaxTextMessageBufferSize(properties.getWs().getMaxMessageBytes());
        c.setMaxBinaryMessageBufferSize(1024);
        c.setMaxSessionIdleTimeout(properties.getWs().getIdleTimeout().toMillis() * 2);
        return c;
    }

    static final class TicketInterceptor implements HandshakeInterceptor {
        private final WsTicketService tickets;

        TicketInterceptor(WsTicketService tickets) {
            this.tickets = tickets;
        }

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler wsHandler, Map<String, Object> attributes) {
            String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams()
                    .getFirst("ticket");
            AuthPrincipal principal = tickets.consume(ticket);
            if (principal == null) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            attributes.put(WsRegistry.ATTR_PRINCIPAL, principal);
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Exception exception) {
        }
    }
}
