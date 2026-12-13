package io.github.shubhkumar1.gatekeeper.gateway.event;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
public class LocalTrafficMonitor extends OncePerRequestFilter {
    public static final String CIRCUIT = "gateway.circuit", ATTEMPTS = "gateway.attempts";
    public static final String UPSTREAM = LocalTrafficMonitor.class.getName() + ".upstream";
    public static final String TENANT = LocalTrafficMonitor.class.getName() + ".tenant";
    private static final Logger LOG = LoggerFactory.getLogger(LocalTrafficMonitor.class);
    private static final DefaultRedisScript<Long> APPEND = new DefaultRedisScript<>("""
            redis.call('LPUSH', KEYS[1], ARGV[1])
            redis.call('LTRIM', KEYS[1], 0, 999)
            return redis.call('EXPIRE', KEYS[1], 1800)
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final io.micrometer.core.instrument.MeterRegistry meters;
    public record RequestRecord(String id, long time, String path, String method, String service, int status, long ms, Object circuit, Object attempts, String traceId, Object release, Object cache) {}

    public LocalTrafficMonitor(StringRedisTemplate redis, ObjectMapper json, io.micrometer.core.instrument.MeterRegistry meters) {
        this.meters = meters;
        this.redis = redis;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getRequestURI().equals("/_gatekeeper/traffic")) {
            response.setStatus(404);
            return;
        }
        String id = UUID.randomUUID().toString();
        response.setHeader("X-GateKeeper-Request-Id", id);
        long start = System.nanoTime();
        int status = 500;
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            Object tenant = request.getAttribute(TENANT);
            if (tenant instanceof Long organizationId) {
                Object upstream = request.getAttribute(UPSTREAM);
                var context = io.opentelemetry.api.trace.Span.current().getSpanContext();
                String trace = context.isValid() ? context.getTraceId() : null;
                long elapsed = System.nanoTime() - start;
                meters.timer("gatekeeper.request", "status", Integer.toString(status))
                        .record(elapsed, TimeUnit.NANOSECONDS);
                Object attempts = request.getAttribute(ATTEMPTS);
                if (attempts instanceof Integer n && n > 1) meters.counter("gatekeeper.retries").increment(n - 1);
                Object circuit = request.getAttribute(CIRCUIT);
                if ("OPEN / blocked".equals(circuit)) meters.counter("gatekeeper.blocked").increment();
                LOG.atInfo().addKeyValue("request_id", id).addKeyValue("status", status)
                        .addKeyValue("elapsed_ms", elapsed / 1000000).addKeyValue("attempts", attempts)
                        .addKeyValue("circuit", circuit).log("Gateway request");
                var row = new RequestRecord(id, System.currentTimeMillis(), request.getRequestURI(), request.getMethod(),
                        upstream == null ? "gateway" : upstream.toString(), status,
                        TimeUnit.NANOSECONDS.toMillis(elapsed), circuit, attempts, trace, request.getAttribute("release.color"), request.getAttribute("release.cache"));
                try {
                    redis.execute(APPEND, List.of("gateway:traffic:" + organizationId), json.writeValueAsString(row));
                } catch (RuntimeException unavailable) {
                    LOG.warn("Could not record gateway request {}", id);
                }
            }
        }
    }
}
