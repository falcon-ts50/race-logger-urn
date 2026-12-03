package io.github.falconts50.racelogger.configuration;

import io.github.falconts50.racelogger.web.BrowserPresenceHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@RequiredArgsConstructor
public class BrowserPresenceConfiguration implements WebSocketConfigurer {
    private final BrowserPresenceHandler handler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Spring's default same-origin policy includes the actual loopback server port.
        registry.addHandler(handler, "/api/application/presence");
    }
}
