package io.github.shubhkumar1.gatekeeper.gateway.event;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AccessEventPublisher {
    public record AccessEvent(String eventId, Long organizationId, String routeId, String method,
                              int status, String outcome, long durationMs, Instant occurredAt) {}

    // Lease using server time. A crashed sender leaves events eligible for redelivery.
    static final DefaultRedisScript<List> CLAIM = new DefaultRedisScript<>("""
        local time = redis.call('TIME')
        local now = time[1]*1000 + math.floor(time[2]/1000)
        local rows = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now, 'LIMIT', 0, 256)
        for _, row in ipairs(rows) do
          redis.call('ZADD', KEYS[1], now+15000, row)
        end
        return rows
        """, List.class);

    private final KafkaTemplate<String,String> kafka;
    private final ObjectMapper json;
    private final StringRedisTemplate redis;
    private final String topic, key;
    private final Counter accepted, delivered, retries, lost;
    private final AtomicLong depth = new AtomicLong();
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile long resumeAt;

    public AccessEventPublisher(KafkaTemplate<String,String> kafka, ObjectMapper json,
            StringRedisTemplate redis, MeterRegistry metrics,
            @Value("${gateway.kafka.access-topic}") String topic,
            @Value("${GATEKEEPER_OUTBOX_NAMESPACE:default}") String namespace) {
        this.kafka = kafka;
        this.json = json;
        this.redis = redis;
        this.topic = topic;
        this.key = "gk:outbox:v1:" + namespace + ":" + topic;
        accepted = metrics.counter("gatekeeper.outbox.accepted");
        delivered = metrics.counter("gatekeeper.outbox.delivered");
        retries = metrics.counter("gatekeeper.outbox.retries");
        lost = metrics.counter("gatekeeper.outbox.enqueue.failures");
        metrics.gauge("gatekeeper.outbox.pending", depth);
    }

    public void publish(GatewayRoute route, String method, int status, String outcome, long durationMs) {
        var event = new AccessEvent(UUID.randomUUID().toString(), route == null ? null : route.getOrganizationId(),
                route == null ? null : route.getRouteId(), method, status, outcome, durationMs, Instant.now());
        try {
            redis.opsForZSet().add(key, json.writeValueAsString(event), System.currentTimeMillis());
            accepted.increment();
        } catch (RuntimeException failure) {
            lost.increment();
            LoggerFactory.getLogger(getClass()).error("Outbox enqueue failed for {}", event.eventId());
        }
    }

    @Scheduled(fixedDelay = 50)
    public void tick() {
        if (System.currentTimeMillis() < resumeAt || !busy.compareAndSet(false,true)) return;
        Thread.startVirtualThread(() -> {
            try {
                drain();
            } catch (Exception failure) {
                retries.increment();
                resumeAt = System.currentTimeMillis() + 2000;
                LoggerFactory.getLogger(getClass()).warn("Outbox delivery deferred ({})", failure.getClass().getSimpleName());
            } finally {
                busy.set(false);
            }
        });
    }

    void drain() throws Exception {
        depth.set(redis.opsForZSet().zCard(key));
        if (depth.get() == 0) return;
        List<?> batch = redis.execute(CLAIM, List.of(key));
        var pending = new LinkedHashMap<String, CompletableFuture<?>>();
        try {
            for (Object row : batch) {
                String payload = (String) row;
                String id = json.readValue(payload, AccessEvent.class).eventId();
                pending.put(payload, kafka.send(topic, id, payload));
            }
            CompletableFuture.allOf(pending.values().toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
        } finally {
            Object[] confirmed = pending.entrySet().stream()
                    .filter(e -> e.getValue().isDone() && !e.getValue().isCompletedExceptionally())
                    .map(Map.Entry::getKey).toArray();
            if (confirmed.length > 0) delivered.increment(redis.opsForZSet().remove(key, confirmed));
        }
    }
}
