package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientPolicyTests {
    private final ManagementApiClient management = mock(ManagementApiClient.class);
    private final ClientPolicy policy = new ClientPolicy(management, "192.0.2.1", "1:private");
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test void onlyOneAddressFromTrustedPeer() {
        request.setRemoteAddr("192.0.2.2");
        request.addHeader("X-Forwarded-For", "192.0.2.3");
        assertEquals("192.0.2.2", policy.address(request));
        request.setRemoteAddr("192.0.2.1");
        assertEquals("192.0.2.3", policy.address(request));
        request.addHeader("X-Forwarded-For", "192.0.2.4");
        assertEquals("192.0.2.1", policy.address(request));
    }

    @Test void failClosedAndSendOnlyDigest() {
        var route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("private");
        assertEquals("KEY_DENIED", assertThrows(GatewayPolicyException.class,
                () -> policy.authorize(route, request)).getOutcome());
        request.addHeader("X-API-Key", "gk_" + "0".repeat(64));
        when(management.accepts(eq(route), matches("[0-9a-f]{64}"))).thenReturn(true).thenThrow(new RuntimeException());
        policy.authorize(route, request);
        assertEquals("KEY_STORE_DOWN", assertThrows(GatewayPolicyException.class,
                () -> policy.authorize(route, request)).getOutcome());
    }
}
