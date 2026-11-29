package com.starcharge.server.owner;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.ChargingMeters;
import com.starcharge.server.security.OwnerTokens;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;

import javax.annotation.PreDestroy;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class OwnerMeterSocket extends TextWebSocketHandler implements WebSocketConfigurer {
    private static final String LINK = "meterSubscription";
    private final OwnerTokens tokens;
    private final ChargingMeters meters;
    private final ObjectMapper json;
    private final ScheduledThreadPoolExecutor updates =
            new ScheduledThreadPoolExecutor(
                    4,
                    r -> {
                        Thread thread = new Thread(r, "owner-meter-stream");
                        thread.setDaemon(true);
                        return thread;
                    });

    OwnerMeterSocket(OwnerTokens tokens, ChargingMeters meters, ObjectMapper json) {
        this.tokens = tokens;
        this.meters = meters;
        this.json = json;
        updates.setRemoveOnCancelPolicy(true);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this, "/ws/v1/owner-meter");
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(2048);
        Subscription link = new Subscription();
        session.getAttributes().put(LINK, link);
        link.task =
                updates.scheduleWithFixedDelay(() -> push(session, link), 1, 1, TimeUnit.SECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message)
            throws IOException {
        Subscription link = (Subscription) session.getAttributes().get(LINK);
        try {
            JsonNode request = json.readTree(message.getPayload());
            if (link.token != null || request == null || !request.path("token").isTextual())
                throw new IllegalArgumentException();
            link.orderNo = UUID.fromString(request.path("orderNo").asText()).toString();
            link.token = request.get("token").asText();
        } catch (IllegalArgumentException
                | com.fasterxml.jackson.core.JsonProcessingException bad) {
            session.close(CloseStatus.BAD_DATA);
        }
    }

    private void push(WebSocketSession session, Subscription link) {
        try {
            if (!session.isOpen()) {
                if (link.task != null) link.task.cancel(false);
                return;
            }
            if (link.token == null) {
                if (System.nanoTime() - link.opened > TimeUnit.SECONDS.toNanos(5))
                    session.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            long owner = tokens.verify(link.token);
            ChargingMeters.Snapshot snapshot = meters.snapshot(owner, link.orderNo);
            String payload = json.writeValueAsString(snapshot);
            long now = System.nanoTime();
            if (!payload.equals(link.previous)
                    || now - link.lastSent >= TimeUnit.SECONDS.toNanos(12)) {
                link.lastSent = now;
                session.sendMessage(new TextMessage(payload));
                link.previous = payload;
            }
            if ("AWAITING_REVIEW".equals(snapshot.state)
                    || "PENDING_PAYMENT".equals(snapshot.state)
                    || "COMPLETED".equals(snapshot.state)
                    || "CANCELLED".equals(snapshot.state)) session.close(CloseStatus.NORMAL);
        } catch (JWTVerificationException e) {
            close(session, new CloseStatus(4401, "请重新登录"));
        } catch (AdminProblem e) {
            close(session, new CloseStatus(4404, "订单不可访问"));
        } catch (Exception e) {
            close(session, CloseStatus.SERVER_ERROR);
        }
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
            /* already disconnected */
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Subscription link = (Subscription) session.getAttributes().remove(LINK);
        if (link != null && link.task != null) link.task.cancel(false);
    }

    @PreDestroy
    void shutdown() {
        updates.shutdownNow();
    }

    private static class Subscription {
        final long opened = System.nanoTime();
        String orderNo, previous;
        volatile String token;
        long lastSent;
        volatile ScheduledFuture<?> task;
    }
}
