package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
final class ClientPolicy {
    private final ManagementApiClient management;
    private final Set<String> proxies;
    private final Set<String> protectedRoutes;

    ClientPolicy(ManagementApiClient management,
                 @Value("${GATEKEEPER_TRUSTED_PROXIES:}") String proxies,
                 @Value("${GATEKEEPER_KEY_ROUTES:}") String routes) {
        this.management = management;
        this.proxies = entries(proxies);
        protectedRoutes = entries(routes);
        for (String key : protectedRoutes) {
            if (!key.matches("[1-9][0-9]*:[^: ]+")) throw new IllegalArgumentException("Expected tenantId:routeId");
        }
    }

    private Set<String> entries(String list) {
        return Arrays.stream(list.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    String address(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (!proxies.contains(peer)) return peer;
        var headers = Collections.list(request.getHeaders("X-Forwarded-For"));
        if (headers.size() != 1) return peer;
        String ip = headers.getFirst().trim();
        if (!ip.matches("[0-9a-fA-F:]{2,45}|[0-9]{1,3}(\\.[0-9]{1,3}){3}")
                || (!ip.contains(":") && !ip.contains("."))) return peer;
        try {
            return InetAddress.getByName(ip).getHostAddress();
        } catch (UnknownHostException invalid) {
            return peer;
        }
    }

    void authorize(GatewayRoute route, HttpServletRequest request) {
        if (!protectedRoutes.contains(route.getOrganizationId() + ":" + route.getRouteId())) return;
        var keys = Collections.list(request.getHeaders("X-API-Key"));
        if (keys.size() == 1 && keys.getFirst().matches("gk_[a-f0-9]{64}")) {
            try {
                String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(keys.getFirst().getBytes(StandardCharsets.US_ASCII)));
                if (management.accepts(route, digest)) return;
            } catch (Exception unavailable) {
                throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, "Key verification unavailable", "KEY_STORE_DOWN");
            }
        }
        throw new GatewayPolicyException(HttpStatus.UNAUTHORIZED, "Valid API key required", "KEY_DENIED");
    }
}
