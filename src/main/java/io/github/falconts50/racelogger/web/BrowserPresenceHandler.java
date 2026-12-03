package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** One connection per page. Background tabs stay connected; closing any other tab is harmless. */
@Component
@Slf4j
@RequiredArgsConstructor
public final class BrowserPresenceHandler extends TextWebSocketHandler {
    private final ApplicationLifecycle application;
    private final JsonMapper json;
    private final Map<String, WebSocketSession> pages = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        session.setTextMessageSizeLimit(1024);
        session.setBinaryMessageSizeLimit(1024);
        var safe = new ConcurrentWebSocketSessionDecorator(session, 1000, 4096);
        pages.put(session.getId(), safe);
        boolean accepted = application.connect(session.getId());
        send(safe, new TextMessage(json.writeValueAsString(application.status())));
        if (!accepted) close(safe, CloseStatus.GOING_AWAY);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        // This is a presence channel, not a second command API.
        close(session, CloseStatus.POLICY_VIOLATION);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        pages.remove(session.getId());
        application.disconnect(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        close(session, CloseStatus.SERVER_ERROR);
    }

    @EventListener
    public void ping(ApplicationLifecycle.PresencePing ignored) {
        pages.values().forEach(session -> send(session, new PingMessage()));
    }

    @EventListener
    public void stopping(ApplicationLifecycle.ShutdownRequested event) {
        var message = new TextMessage(json.writeValueAsString(event.status()));
        pages.values().forEach(session -> send(session, message));
    }

    private void send(WebSocketSession session, WebSocketMessage<?> message) {
        try { session.sendMessage(message); }
        catch (IOException | RuntimeException failure) {
            log.debug("Browser presence connection closed: {}", failure.toString());
            close(session, CloseStatus.SERVER_ERROR);
        }
    }

    private void close(WebSocketSession session, CloseStatus status) {
        pages.remove(session.getId());
        application.disconnect(session.getId());
        try { session.close(status); }
        catch (IOException ignored) { /* Already disconnected. */ }
    }
}
