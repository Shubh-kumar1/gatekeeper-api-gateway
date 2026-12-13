package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayErrorResponse;
import io.github.shubhkumar1.gatekeeper.gateway.event.AccessEventPublisher;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import io.github.shubhkumar1.gatekeeper.gateway.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import io.github.shubhkumar1.gatekeeper.gateway.event.LocalTrafficMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class GatewayService {
    private static final Logger LOG = LoggerFactory.getLogger(GatewayService.class);
    private static final int MAX_REQUEST_BYTES = 10 * 1024 * 1024;
    private final RouteRegistry routes;
    private final ObjectMapper json;
    private final RateLimitService rateLimit;
    private final UpstreamProxy proxy;
    private final IdempotencyService idempotency;
    private final AccessEventPublisher events;
    private final ClientPolicy clients;

    public GatewayService(RouteRegistry routes, ObjectMapper json, RateLimitService rateLimit, UpstreamProxy proxy,
                          IdempotencyService idempotency, AccessEventPublisher events, ClientPolicy clients) {
        this.routes = routes;
        this.json = json;
        this.rateLimit = rateLimit;
        this.proxy = proxy;
        this.idempotency = idempotency;
        this.events = events;
        this.clients = clients;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long started = System.nanoTime();
        String correlationId = correlationId(request);
        var compiled = routes.find(request.getRequestURI()).orElse(null);
        var route = compiled == null ? null : compiled.getGatewayRoute();
        if (route != null) request.setAttribute(LocalTrafficMonitor.TENANT, route.getOrganizationId());
        var policy = new HttpHeaders();
        String outcome;
        ResponseEntity<byte[]> result;

        try {
            if (route == null) {
                throw new GatewayPolicyException(HttpStatus.NOT_FOUND, "No active route matches this request", "ROUTE_NOT_FOUND");
            }
            if (!route.getAllowedMethods().contains(request.getMethod())) {
                policy.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));
                throw new GatewayPolicyException(HttpStatus.METHOD_NOT_ALLOWED,
                        "HTTP method is not allowed for this route", "METHOD_NOT_ALLOWED");
            }
            RateLimitResult limit = rateLimit.check(route, clients.address(request));
            if (limit.getLimit() > 0) {
                policy.set("X-RateLimit-Limit", Long.toString(limit.getLimit()));
                policy.set("X-RateLimit-Remaining", Long.toString(limit.getRemaining()));
            }
            if (!limit.isAllowed()) {
                policy.set(HttpHeaders.RETRY_AFTER, Long.toString(limit.getRetryAfterSeconds()));
                throw new GatewayPolicyException(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded", "RATE_LIMITED");
            }

            clients.authorize(route, request);
            byte[] body = readBody(request);
            result = idempotency.execute(route, request, body, () -> proxy.forward(compiled, request, body, correlationId));
            outcome = result.getHeaders().containsHeader("Idempotency-Replayed") ? "REPLAYED" : "FORWARDED";
        } catch (GatewayPolicyException failure) {
            outcome = failure.getOutcome();
            policy.setContentType(MediaType.APPLICATION_JSON);
            var error = new GatewayErrorResponse(failure.getStatus().value(), failure.getMessage(),
                    correlationId, LocalDateTime.now());
            result = ResponseEntity.status(failure.getStatus()).body(json.writeValueAsBytes(error));
        }

        var headers = new HttpHeaders();
        headers.putAll(result.getHeaders());
        headers.putAll(policy);
        headers.set("X-Correlation-ID", correlationId);
        try {
            events.publish(route, request.getMethod(), result.getStatusCode().value(), outcome,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        } catch (TaskRejectedException busy) {
            LOG.warn("Access-event queue is full. Dropped event for request {}", correlationId);
        }
        return ResponseEntity.status(result.getStatusCode()).headers(headers).body(result.getBody());
    }

    private byte[] readBody(HttpServletRequest request) {
        try {
            if (request.getContentLengthLong() > MAX_REQUEST_BYTES) {
                throw new GatewayPolicyException(HttpStatus.CONTENT_TOO_LARGE,
                        "Request body exceeds 10 MiB", "REQUEST_TOO_LARGE");
            }
            byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length <= MAX_REQUEST_BYTES) return body;
        } catch (IOException failure) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST, "Could not read request body", "INVALID_REQUEST");
        }
        throw new GatewayPolicyException(HttpStatus.CONTENT_TOO_LARGE, "Request body exceeds 10 MiB", "REQUEST_TOO_LARGE");
    }

    private String correlationId(HttpServletRequest request) {
        String value = request.getHeader("X-Correlation-ID");
        return value != null && value.matches("[A-Za-z0-9_.:-]{1,100}") ? value : UUID.randomUUID().toString();
    }
}
