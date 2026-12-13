package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class IdempotencyService {
    private static final Logger LOG = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Duration RETENTION = Duration.ofHours(24);
    private static final DefaultRedisScript<Long> COMPLETE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                local remaining = redis.call('PTTL', KEYS[1])
                if remaining > 0 then
                    redis.call('PSETEX', KEYS[1], remaining, ARGV[2])
                    return 1
                end
            end
            return 0
            """, Long.class);

    public record SavedResponse(String fingerprint, int status, Map<String, List<String>> headers, byte[] body) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public IdempotencyService(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public ResponseEntity<byte[]> execute(GatewayRoute route, HttpServletRequest request, byte[] body,
                                          Supplier<ResponseEntity<byte[]>> forward) {
        if (!route.isIdempotencyEnabled() || !"POST".equals(request.getMethod())) return forward.get();

        String key = request.getHeader("Idempotency-Key");
        if (key == null || !key.matches("[!-~]{1,128}")) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Provide an Idempotency-Key of 1 to 128 visible ASCII characters", "IDEMPOTENCY_KEY_REQUIRED");
        }
        String redisKey = "gateway:idem:" + route.getOrganizationId() + ":" + route.getId() + ":" + hash(key);
        String fingerprint = fingerprint(request, body);
        String claim = "pending:" + fingerprint + ":" + UUID.randomUUID();
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(redisKey, claim, RETENTION))) {
                return replay(redis.opsForValue().get(redisKey), fingerprint);
            }
        } catch (DataAccessException failure) {
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Idempotency storage is unavailable", "POLICY_UNAVAILABLE");
        }

        // If an upstream call fails ambiguously, retain the claim rather than sending the same write again.
        ResponseEntity<byte[]> result;
        try {
            result = forward.get();
        } catch (GatewayPolicyException failure) {
            if ("CIRCUIT_OPEN".equals(failure.getOutcome()) || "ROUTE_BUSY".equals(failure.getOutcome())) {
                try {
                    redis.execute(new DefaultRedisScript<Long>(
                            "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) end return 0",
                            Long.class), List.of(redisKey), claim);
                } catch (DataAccessException unavailable) {
                    LOG.warn("Could not release unused claim for route {}", route.getId());
                }
            }
            throw failure;
        }
        var saved = new SavedResponse(fingerprint, result.getStatusCode().value(),
                result.getHeaders().asMultiValueMap(), result.getBody());
        try {
            redis.execute(COMPLETE, List.of(redisKey), claim, json.writeValueAsString(saved));
        } catch (DataAccessException failure) {
            LOG.warn("Could not save the idempotent response for route {}", route.getId());
        }
        return result;
    }

    private ResponseEntity<byte[]> replay(String entry, String fingerprint) {
        if (entry == null || entry.startsWith("pending:")) {
            throw new GatewayPolicyException(HttpStatus.CONFLICT,
                    "A request with this key is pending or its outcome is unknown", "IDEMPOTENCY_PENDING");
        }
        var saved = json.readValue(entry, SavedResponse.class);
        if (!saved.fingerprint().equals(fingerprint)) {
            throw new GatewayPolicyException(HttpStatus.CONFLICT,
                    "This idempotency key belongs to a different request", "IDEMPOTENCY_CONFLICT");
        }
        var headers = new HttpHeaders();
        saved.headers().forEach(headers::put);
        headers.set("Idempotency-Replayed", "true");
        return ResponseEntity.status(saved.status()).headers(headers).body(saved.body());
    }

    private String fingerprint(HttpServletRequest request, byte[] body) {
        var headers = new TreeMap<String, List<String>>();
        for (String name : Collections.list(request.getHeaderNames())) {
            String normalized = name.toLowerCase(Locale.ROOT);
            // Transport framing and per-attempt tracing can change between retries.
            if (!List.of("connection", "content-length", "transfer-encoding", "x-correlation-id",
                    "traceparent", "tracestate").contains(normalized)) {
                headers.put(normalized, Collections.list(request.getHeaders(name)));
            }
        }
        return hash(json.writeValueAsString(List.of(request.getRequestURI(),
                request.getQueryString() == null ? "" : request.getQueryString(), headers, digest(body))));
    }

    private String hash(String value) {
        return digest(value.getBytes(StandardCharsets.UTF_8));
    }

    private String digest(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
