package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.event.LocalTrafficMonitor;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;

class RouteGuardTests {
    private final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/test");
    private final RouteGuard guard = new RouteGuard();

    @Test void blocksAfterThreeLogicalFailures() {
        for (int i = 0; i < 3; i++) guard.execute(req, 2000, left -> ResponseEntity.status(500).build());
        assertEquals("CIRCUIT_OPEN", assertThrows(GatewayPolicyException.class,
                () -> guard.execute(req, 2000, left -> fail())).getOutcome());
        assertEquals(0, req.getAttribute(LocalTrafficMonitor.ATTEMPTS));
    }

    @Test void permitsOnlyOneRecoveryProbe() {
        var circuit = new RouteGuard(Duration.ZERO);
        for (int i = 0; i < 3; i++) circuit.execute(req, 2000, left -> ResponseEntity.status(500).build());
        circuit.execute(req, 2000, left -> {
            assertThrows(GatewayPolicyException.class, () -> circuit.execute(
                    new MockHttpServletRequest(), 2000, n -> fail()));
            return ResponseEntity.ok().build();
        });
        assertTrue(req.getAttribute(LocalTrafficMonitor.CIRCUIT).toString().endsWith("CLOSED"));
    }

    @Test void boundsRetriesAndSkipsWrites() {
        guard.execute(req, 2000, left -> ResponseEntity.status(503).build());
        assertEquals(3, req.getAttribute(LocalTrafficMonitor.ATTEMPTS));
        req.setMethod("POST");
        guard.execute(req, 2000, left -> ResponseEntity.status(503).build());
        assertEquals(1, req.getAttribute(LocalTrafficMonitor.ATTEMPTS));
    }

    @Test void limitsParallelAdmissions() { occupy(12); }

    private void occupy(int slots) {
        if (slots == 0) {
            assertEquals("ROUTE_BUSY", assertThrows(GatewayPolicyException.class,
                    () -> guard.execute(req, 2000, left -> fail())).getOutcome());
            return;
        }
        guard.execute(new MockHttpServletRequest(), 2000, left -> {
            occupy(slots - 1);
            return ResponseEntity.ok().build();
        });
    }

    @Test void unavailableRateStoreFailsClosed() {
        var route = mock(GatewayRoute.class);
        when(route.getRequestsPerMinute()).thenReturn(2);
        var limits = new RateLimitService(mock(StringRedisTemplate.class));
        assertEquals("POLICY_UNAVAILABLE", assertThrows(GatewayPolicyException.class,
                () -> limits.check(route, "127.0.0.1")).getOutcome());
    }
}
