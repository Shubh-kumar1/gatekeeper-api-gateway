package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.config.UpstreamPolicy;
import io.github.shubhkumar1.gatekeeper.gateway.event.LocalTrafficMonitor;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import io.github.shubhkumar1.gatekeeper.gateway.model.CompiledRoute;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;

@Component
public class UpstreamProxy {
    private final UpstreamPolicy policy;

    public UpstreamProxy(UpstreamPolicy policy) {
        this.policy = policy;
    }

    private static final Set<String> NON_FORWARDABLE = Set.of("connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "host",
            "content-length", "expect", "http2-settings", "x-gatekeeper-request-id", "x-gatekeeper-console-key");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public ResponseEntity<byte[]> forward(CompiledRoute compiled, HttpServletRequest request,
                                          byte[] body, String correlationId) {
        var route = compiled.getGatewayRoute();
        try {
            HttpHeaders headers = new HttpHeaders();
            Collections.list(request.getHeaderNames()).forEach(name ->
                    headers.put(name, Collections.list(request.getHeaders(name))));
            filter(headers);
            applyRules(headers, compiled, "REQUEST");
            filter(headers);
            headers.set("X-Correlation-ID", correlationId);

            URI destination = target(compiled, request);
            if (!policy.permits(route.getOrganizationId(), destination)) {
                throw new GatewayPolicyException(HttpStatus.FORBIDDEN, "Upstream is not approved for this tenant", "UPSTREAM_DENIED");
            }
            request.setAttribute(LocalTrafficMonitor.UPSTREAM, destination.getHost());
            var outbound = HttpRequest.newBuilder(destination)
                    .timeout(Duration.ofMillis(route.getResponseTimeoutMs()))
                    .method(request.getMethod(), body.length == 0
                            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            headers.forEach((name, values) -> values.forEach(value -> outbound.header(name, value)));
            var response = client.send(outbound.build(), info -> new LimitedBodySubscriber(10L * 1024 * 1024));

            var responseHeaders = new HttpHeaders();
            response.headers().map().forEach(responseHeaders::addAll);
            filter(responseHeaders);
            applyRules(responseHeaders, compiled, "RESPONSE");
            filter(responseHeaders);
            return ResponseEntity.status(response.statusCode()).headers(responseHeaders).body(response.body());
        } catch (HttpTimeoutException failure) {
            throw new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT, "Upstream request timed out", "TARGET_TIMEOUT");
        } catch (IOException | IllegalArgumentException failure) {
            throw unavailable();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private URI target(CompiledRoute compiled, HttpServletRequest request) {
        var route = compiled.getGatewayRoute();
        URI base = URI.create(route.getTargetBaseUrl());
        if (base.getScheme() == null || base.getHost() == null || base.getUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || !Set.of("http", "https").contains(base.getScheme().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Invalid upstream base URL");
        }
        String suffix = compiled.getPathPattern()
                .extractPathWithinPattern(PathContainer.parsePath(request.getRequestURI())).value();
        String prefix = route.getTargetPathPrefix();
        if (!prefix.startsWith("/") || prefix.contains("?") || prefix.contains("#")) {
            throw new IllegalArgumentException("Invalid upstream path prefix");
        }
        String path = joinPath(joinPath(base.getRawPath(), prefix), suffix);
        return URI.create(base.getScheme() + "://" + base.getRawAuthority() + path
                + (request.getQueryString() == null ? "" : "?" + request.getQueryString()));
    }

    private String joinPath(String left, String right) {
        if (right.isEmpty()) return left.isEmpty() ? "/" : left;
        return left.replaceFirst("/+$", "") + "/" + right.replaceFirst("^/+", "");
    }

    private void filter(HttpHeaders headers) {
        var blocked = new HashSet<>(NON_FORWARDABLE);
        for (String value : headers.getOrEmpty(HttpHeaders.CONNECTION)) {
            for (String name : value.split(",")) blocked.add(name.trim().toLowerCase(Locale.ROOT));
        }
        headers.headerNames().stream().filter(name -> blocked.contains(name.toLowerCase(Locale.ROOT)))
                .toList().forEach(headers::remove);
    }

    private void applyRules(HttpHeaders headers, CompiledRoute route, String direction) {
        for (var rule : route.getGatewayRoute().getHeaderRules()) {
            if (!direction.equals(rule.getDirection())) continue;
            if ("REMOVE".equals(rule.getAction())) headers.remove(rule.getHeaderName());
            if ("ADD".equals(rule.getAction())) headers.add(rule.getHeaderName(), rule.getHeaderValue());
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.BAD_GATEWAY, "Upstream service unavailable", "TARGET_ERROR");
    }
}
