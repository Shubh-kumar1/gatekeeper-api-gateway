package io.github.shubhkumar1.gatekeeper.gateway;

import io.github.shubhkumar1.gatekeeper.gateway.config.UpstreamPolicy;
import java.net.URI;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpstreamPolicyTests {
    @Test void approvesOnlyTheConfiguredTenantSchemeHostAndPort() {
        var policy = new UpstreamPolicy("7=https://orders.internal,8=http://localhost:18083");
        assertTrue(policy.permits(7L, URI.create("https://orders.internal:443/orders?id=1")));
        assertFalse(policy.permits(8L, URI.create("https://orders.internal/orders")));
        assertFalse(policy.permits(7L, URI.create("http://orders.internal/orders")));
        assertFalse(policy.permits(7L, URI.create("https://orders.internal:8443/orders")));
        assertFalse(new UpstreamPolicy("").permits(7L, URI.create("https://orders.internal/orders")));
    }
}
