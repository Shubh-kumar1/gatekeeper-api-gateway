package io.github.shubhkumar1.gatekeeper.gateway;

import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.service.GatewayService;
import io.github.shubhkumar1.gatekeeper.gateway.service.RouteRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {"spring.kafka.admin.auto-create=false", "spring.kafka.listener.auto-startup=false"})
class SmartGatewayServiceApplicationTests {
    @MockitoBean ManagementApiClient management;
    @Autowired RouteRegistry registry;
    @Autowired GatewayService gateway;

    @Test
    void matchesRoutesAndEnforcesConfiguredMethods() {
        GatewayRoute route = new GatewayRoute();
        route.setPathPattern("/orders/**");
        route.setAllowedMethods(Set.of("GET"));
        registry.replaceAll(List.of(route));
        assertEquals(404, gateway.handle(new MockHttpServletRequest("GET", "/other")).getStatusCode().value());
        var wrongMethod = gateway.handle(new MockHttpServletRequest("POST", "/orders/42"));
        assertEquals(405, wrongMethod.getStatusCode().value());
        assertEquals("GET", wrongMethod.getHeaders().getFirst("Allow"));
        assertEquals(501, gateway.handle(new MockHttpServletRequest("GET", "/orders/42")).getStatusCode().value());
    }
}
