package dev.meterpay;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
@EnableWebSocket
class Updates extends TextWebSocketHandler implements WebSocketConfigurer {
    private final ConcurrentHashMap<WebSocketSession,String> clients = new ConcurrentHashMap<>();
    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final String namespace = java.util.UUID.randomUUID().toString();

    Updates(StringRedisTemplate redis,@Value("${CACHE_ENABLED:false}") boolean enabled) {
        this.redis = redis;
        this.enabled = enabled;
    }

    long units(String tenant,long revision,LongSupplier query) {
        if (!enabled) return query.getAsLong();
        String key = "meterpay:"+namespace+":"+tenant+":"+revision;
        try {
            String value = redis.opsForValue().get(key);
            if (value!=null) return Long.parseLong(value);
        } catch (RuntimeException unavailable) { return query.getAsLong(); }
        long value = query.getAsLong();
        try { redis.opsForValue().set(key,Long.toString(value),Duration.ofMinutes(2)); }
        catch (RuntimeException unavailable) { /* SQL remains authoritative. */ }
        return value;
    }

    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this,"/live");
    }
    public void afterConnectionEstablished(WebSocketSession session) {
        clients.put(session,Billing.tenant(session.getPrincipal()));
    }
    public void afterConnectionClosed(WebSocketSession session,CloseStatus status) {
        clients.remove(session);
    }
    void changed(String tenant) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCommit() {
                clients.forEach((session,owner) -> {
                    if (!tenant.equals(owner)) return;
                    synchronized(session) {
                        try { session.sendMessage(new TextMessage("refresh")); }
                        catch (IOException | IllegalStateException e) { clients.remove(session); }
                    }
                });
            }
        });
    }
}
