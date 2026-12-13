package io.github.shubhkumar1.gatekeeper.gateway.config;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class UpstreamPolicy {
    private final Map<Long, Set<String>> origins = new HashMap<>();

    /** Entries are deployment-owned tenantId=origin pairs, separated by commas. */
    public UpstreamPolicy(@Value("${gateway.allowed-upstreams:}") String configuration) {
        for (String entry : configuration.split(",")) {
            if (entry.isBlank()) continue;
            String[] pair = entry.trim().split("=", 2);
            if (pair.length != 2) throw new IllegalArgumentException("Expected tenantId=upstreamOrigin");
            long tenant = Long.parseLong(pair[0].trim());
            URI uri = URI.create(pair[1].trim());
            if (uri.getRawQuery() != null || (!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
                throw new IllegalArgumentException("Upstream allowlist entries must be origins");
            }
            origins.computeIfAbsent(tenant, ignored -> new HashSet<>()).add(origin(uri));
        }
    }

    public boolean permits(Long organization, URI destination) {
        Set<String> tenant = origins.get(organization);
        return tenant != null && tenant.contains(origin(destination));
    }

    private static String origin(URI uri) {
        String scheme = uri.getScheme();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid HTTP upstream origin");
        }
        int port = uri.getPort() < 0 ? ("https".equalsIgnoreCase(scheme) ? 443 : 80) : uri.getPort();
        return scheme.toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }
}
