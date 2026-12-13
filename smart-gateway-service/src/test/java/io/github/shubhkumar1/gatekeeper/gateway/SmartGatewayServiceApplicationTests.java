package io.github.shubhkumar1.gatekeeper.gateway;

import com.sun.net.httpserver.HttpServer;
import io.github.shubhkumar1.gatekeeper.gateway.dto.HeaderRule;
import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.event.AccessEventPublisher;
import io.github.shubhkumar1.gatekeeper.gateway.service.GatewayService;
import io.github.shubhkumar1.gatekeeper.gateway.service.RouteRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {"management.api.password=integration-gateway-only", "spring.kafka.admin.auto-create=false", "spring.kafka.listener.auto-startup=false"})
class SmartGatewayServiceApplicationTests {
    @MockitoBean io.github.shubhkumar1.gatekeeper.gateway.config.UpstreamPolicy approved;
    @MockitoBean ManagementApiClient management;
    @MockitoBean AccessEventPublisher events;
    @Autowired RouteRegistry registry;
    @Autowired GatewayService gateway;

    @Test
    void preservesUpstreamPathQueryBodyAndStatus() throws Exception {
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            byte[] response = (exchange.getRequestURI() + ":" +
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("X-Upstream", "orders");
            exchange.sendResponseHeaders(201, response.length);
            try (var body = exchange.getResponseBody()) { body.write(response); }
        });
        upstream.start();
        org.mockito.Mockito.when(approved.permits(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        try {
            GatewayRoute route = new GatewayRoute();
            route.setOrganizationId(1L);
            route.setPathPattern("/orders/**");
            route.setTargetBaseUrl("http://127.0.0.1:" + upstream.getAddress().getPort() + "/api");
            route.setTargetPathPrefix("/v1");
            route.setResponseTimeoutMs(2000);
            route.setAllowedMethods(Set.of("POST"));
            var responseRule = new HeaderRule();
            responseRule.setDirection("RESPONSE");
            responseRule.setAction("ADD");
            responseRule.setHeaderName("X-Upstream");
            responseRule.setHeaderValue("checked");
            route.setHeaderRules(List.of(responseRule));
            registry.replaceAll(List.of(route));

            assertEquals(404, gateway.handle(new MockHttpServletRequest("GET", "/other")).getStatusCode().value());
            var wrongMethod = gateway.handle(new MockHttpServletRequest("GET", "/orders/42"));
            assertEquals(405, wrongMethod.getStatusCode().value());
            assertEquals("POST", wrongMethod.getHeaders().getFirst("Allow"));

            var request = new MockHttpServletRequest("POST", "/orders/42");
            request.setQueryString("sku=A%2BB");
            request.setContent("order".getBytes(StandardCharsets.UTF_8));
            var response = gateway.handle(request);
            assertEquals(201, response.getStatusCode().value());
            assertEquals(List.of("orders", "checked"), response.getHeaders().get("X-Upstream"));
            assertEquals("/api/v1/42?sku=A%2BB:order", new String(response.getBody(), StandardCharsets.UTF_8));
        } finally {
            upstream.stop(0);
        }
    }
}
