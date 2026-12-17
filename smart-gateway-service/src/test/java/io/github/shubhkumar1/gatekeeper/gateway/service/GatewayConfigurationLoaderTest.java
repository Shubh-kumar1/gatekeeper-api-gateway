package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import java.net.SocketTimeoutException;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class GatewayConfigurationLoaderTest {
    @Test
    void wrappedReadTimeoutRecoversOnNextRefresh() {
        var client = mock(ManagementApiClient.class);
        var registry = new RouteRegistry(mock(UpstreamProxy.class));
        var loader = new GatewayConfigurationLoader(client, registry);
        when(client.fetchActiveRoutes())
            .thenThrow(new RestClientException("Response extraction failed", new SocketTimeoutException()))
            .thenReturn(List.of());
        loader.run(null);
        assertFalse(registry.fresh());
        loader.retryStartup();
        assertTrue(registry.fresh());
        loader.retryStartup();
        verify(client, times(2)).fetchActiveRoutes();
        loader.refresh();
        verify(client, times(3)).fetchActiveRoutes();
    }
}