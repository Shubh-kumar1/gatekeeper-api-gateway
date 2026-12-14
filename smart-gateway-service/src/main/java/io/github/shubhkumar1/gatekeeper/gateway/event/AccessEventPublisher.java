package io.github.shubhkumar1.gatekeeper.gateway.event;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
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
    @org.springframework.beans.factory.annotation.Value("${gatekeeper.events.enabled:true}")
    private boolean eventsEnabled = true;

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

    private final Path spool;
    private final Counter spooled, restored;
    private long nextScan;

    private void saveLocal(String id, String payload) throws IOException {
        Files.createDirectories(spool);
        Path tmp = spool.resolve(id + ".tmp");
        Files.writeString(tmp, payload, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                StandardOpenOption.SYNC);
        Files.move(tmp, spool.resolve(id + ".json"), StandardCopyOption.ATOMIC_MOVE);
        spooled.increment();
    }

    private void recoverLocal() throws IOException {
        if (System.currentTimeMillis() < nextScan) return;
        nextScan = System.currentTimeMillis() + 500;
        if (!Files.isDirectory(spool)) return;
        try (var files = Files.newDirectoryStream(spool, "*.json")) {
            int remaining = 256;
            for (Path file : files) {
                String payload = Files.readString(file);
                var event = json.readValue(payload, AccessEvent.class);
                if (!file.getFileName().toString().equals(event.eventId() + ".json"))
                    throw new IOException("Outbox ID mismatch");
                redis.opsForZSet().addIfAbsent(key, payload, System.currentTimeMillis());
                Files.delete(file);
                restored.increment();
                if (--remaining == 0) break;
            }
        }
    }

    public AccessEventPublisher(KafkaTemplate<String,String> kafka, ObjectMapper json,
            StringRedisTemplate redis, MeterRegistry metrics,
            @Value("${gateway.kafka.access-topic}") String topic,
            @Value("${GATEKEEPER_OUTBOX_NAMESPACE:default}") String namespace,
            @Value("${GATEKEEPER_SPOOL_DIR:./data/outbox}") String directory) {
        this.kafka = kafka;
        this.json = json;
        this.redis = redis;
        this.topic = topic;
        this.key = "gk:outbox:v1:" + namespace + ":" + topic;
        spool = Path.of(directory).resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString());
        spooled = metrics.counter("gatekeeper.outbox.spooled");
        restored = metrics.counter("gatekeeper.outbox.restored");
        accepted = metrics.counter("gatekeeper.outbox.accepted");
        delivered = metrics.counter("gatekeeper.outbox.delivered");
        retries = metrics.counter("gatekeeper.outbox.retries");
        lost = metrics.counter("gatekeeper.outbox.enqueue.failures");
        metrics.gauge("gatekeeper.outbox.pending", depth);
    }

    // Concurrent callers share one durable write. Nobody returns before its result.
    private static class Batch {
        final Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> rows = new HashSet<>();
        final CompletableFuture<Void> done = new CompletableFuture<>();
    }
    private final Object guard = new Object();
    private Batch open;

    private void enqueue(String payload) {
        Batch batch;
        boolean leader;
        synchronized (guard) {
            leader = open == null;
            if (leader) open = new Batch();
            batch = open;
            batch.rows.add(org.springframework.data.redis.core.ZSetOperations.TypedTuple.of(
                    payload, (double) System.currentTimeMillis()));
            if (batch.rows.size() >= 64) open = null;
        }
        if (leader) {
            java.util.concurrent.locks.LockSupport.parkNanos(3_000_000);
            synchronized (guard) {
                if (open == batch) open = null;
            }
            try {
                Objects.requireNonNull(redis.opsForZSet().add(key, batch.rows));
                batch.done.complete(null);
            } catch (RuntimeException failure) {
                batch.done.completeExceptionally(failure);
            }
        }
        batch.done.join();
    }

    public void publish(GatewayRoute route, String method, int status, String outcome, long durationMs) {
        if (!eventsEnabled) return;
        var event = new AccessEvent(UUID.randomUUID().toString(), route == null ? null : route.getOrganizationId(),
                route == null ? null : route.getRouteId(), method, status, outcome, durationMs, Instant.now());
        try {
            String payload = json.writeValueAsString(event);
            try {
                enqueue(payload);
            } catch (RuntimeException unavailable) {
                saveLocal(event.eventId(), payload);
            }
            accepted.increment();
        } catch (RuntimeException | IOException failure) {
            lost.increment();
            LoggerFactory.getLogger(getClass()).error("Outbox enqueue failed for {}", event.eventId());
        }
    }

    @Scheduled(fixedDelay = 50)
    public void tick() {
        if (!eventsEnabled) return;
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
        try {
            recoverLocal();
        } catch (IOException | RuntimeException failure) {
            LoggerFactory.getLogger(getClass()).warn("Disk outbox restoration deferred ({})", failure.getClass().getSimpleName());
        }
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
