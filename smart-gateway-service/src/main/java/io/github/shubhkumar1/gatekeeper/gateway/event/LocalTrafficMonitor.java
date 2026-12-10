package io.github.shubhkumar1.gatekeeper.gateway.event;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
public class LocalTrafficMonitor extends OncePerRequestFilter {
    public static final String UPSTREAM = LocalTrafficMonitor.class.getName() + ".upstream";
    private static final int CAPACITY = 1000;
    private final ArrayDeque<RequestRecord> recent = new ArrayDeque<>();
    private final ObjectMapper json;
    private final byte[] key;
    private final boolean enabled;

    public record RequestRecord(String id, long time, String path, String method, String service, int status, long ms) {}

    public LocalTrafficMonitor(ObjectMapper json, @Value("${GK_CONSOLE_KEY:}") String key,
                               @Value("${server.address}") String bindAddress,
                               @Value("${gatekeeper.console.enabled:false}") boolean enabled) {
        this.enabled = enabled;
        if (enabled && (key.length() < 32 || !List.of("127.0.0.1", "::1").contains(bindAddress))) {
            throw new IllegalArgumentException("Local console requires a loopback gateway and a GK_CONSOLE_KEY of at least 32 characters");
        }
        this.json = json;
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getRequestURI().equals("/_gatekeeper/traffic")) {
            if (!enabled) {
                response.setStatus(404);
                return;
            }
            String supplied = request.getHeader("X-GateKeeper-Console-Key");
            if (!request.getMethod().equals("GET") || supplied == null ||
                    !MessageDigest.isEqual(key, supplied.getBytes(StandardCharsets.UTF_8))) {
                response.setStatus(403);
                return;
            }
            response.setHeader("Cache-Control", "no-store");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            List<RequestRecord> snapshot;
            synchronized (recent) {
                snapshot = List.copyOf(recent);
            }
            json.writeValue(response.getOutputStream(), snapshot);
            return;
        }

        if (!enabled) {
            chain.doFilter(request, response);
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
            Object upstream = request.getAttribute(UPSTREAM);
            var record = new RequestRecord(id, System.currentTimeMillis(), request.getRequestURI(), request.getMethod(),
                    upstream == null ? "gateway" : upstream.toString(), status,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            synchronized (recent) {
                if (recent.size() == CAPACITY) recent.removeLast();
                recent.addFirst(record);
            }
        }
    }
}
