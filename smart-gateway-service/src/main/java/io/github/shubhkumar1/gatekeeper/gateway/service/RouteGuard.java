package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.event.LocalTrafficMonitor;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongFunction;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

final class RouteGuard {
    private final long cooldown;

    RouteGuard() { this(Duration.ofSeconds(15)); }
    RouteGuard(Duration duration) { cooldown = duration.toNanos(); }
    private record Ticket(long generation, boolean probe) {}
    private int failures, active;
    private long generation, opened;
    private boolean open, probing;

    private synchronized Ticket acquire(HttpServletRequest req) {
        req.setAttribute(LocalTrafficMonitor.ATTEMPTS, 0);
        if (open && (probing || System.nanoTime() - opened < cooldown)) {
            req.setAttribute(LocalTrafficMonitor.CIRCUIT, "OPEN / blocked");
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, "Circuit open", "CIRCUIT_OPEN");
        }
        if (active >= 12) {
            req.setAttribute(LocalTrafficMonitor.CIRCUIT, "Bulkhead full");
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, "Route at capacity", "ROUTE_BUSY");
        }
        probing = open;
        active++;
        return new Ticket(generation, probing);
    }

    private synchronized void finish(HttpServletRequest req, long ticket, boolean failed) {
        active--;
        if (generation != ticket) {
            req.setAttribute(LocalTrafficMonitor.CIRCUIT, "In flight");
            return;
        }
        boolean probe = probing;
        probing = false;
        failures = failed ? failures + 1 : 0;
        open = failures >= 3;
        if (open || probe) generation++;
        if (open) opened = System.nanoTime();
        String state = open ? "OPEN" : "CLOSED";
        req.setAttribute(LocalTrafficMonitor.CIRCUIT, probe ? "HALF-OPEN → " + state :
                failed && !open ? state + " " + failures + "/3" : state);
    }

    ResponseEntity<byte[]> execute(HttpServletRequest req, long timeoutMs,
                                   LongFunction<ResponseEntity<byte[]>> call) {
        Ticket ticket = acquire(req);
        boolean failed = true;
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            boolean safe = !ticket.probe() && ("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()));
            for (int attempt = 1; ; attempt++) {
                long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (left <= 0) throw new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT,
                        "Upstream deadline exceeded", "TARGET_TIMEOUT");
                req.setAttribute(LocalTrafficMonitor.ATTEMPTS, attempt);
                int sleep = ThreadLocalRandom.current().nextInt(25, 51) << (attempt - 1);
                boolean retry = safe && attempt < 3 && left > sleep + 5;
                try {
                    var response = call.apply(left);
                    int code = response.getStatusCode().value();
                    if (!retry || (code != 502 && code != 503 && code != 504)
                            || response.getHeaders().containsHeader("Retry-After")
                            || deadline - System.nanoTime() <= TimeUnit.MILLISECONDS.toNanos(sleep + 5)) {
                        failed = code >= 500;
                        return response;
                    }
                } catch (GatewayPolicyException error) {
                    if (!retry || deadline - System.nanoTime() <= TimeUnit.MILLISECONDS.toNanos(sleep + 5)
                            || !"TARGET_ERROR".equals(error.getOutcome())
                            || Thread.currentThread().isInterrupted()) throw error;
                }
                try {
                    Thread.sleep(sleep);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted", "INTERRUPTED");
                }
            }
        } finally {
            finish(req, ticket.generation(), failed);
        }
    }
}
