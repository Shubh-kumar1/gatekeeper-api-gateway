package io.github.shubhkumar1.gatekeeper.gateway.controller;

import io.github.shubhkumar1.gatekeeper.gateway.dto.responseDto.HealthResponse;
import io.github.shubhkumar1.gatekeeper.gateway.service.RouteRegistry;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/health")
public class HealthController {

    private final RouteRegistry routes;
    private final StringRedisTemplate redis;
    private String serviceName;
    private String serviceDescription;

    public HealthController(@Value("${info.app.name}") String serviceName,
                            @Value("${info.app.description}") String serviceDescription,
                            RouteRegistry routes, StringRedisTemplate redis) {
        this.routes = routes;
        this.redis = redis;
        this.serviceName = serviceName;
        this.serviceDescription = serviceDescription;
    }

    @GetMapping("/ready")
    public ResponseEntity<HealthResponse> ready() {
        if (routes.fresh()) {
            try {
                redis.hasKey("gatekeeper:readiness");
                return health();
            } catch (org.springframework.dao.DataAccessException unavailable) {
                return ResponseEntity.status(503).build();
            }
        }
        return ResponseEntity.status(503).build();
    }

    @GetMapping
    public ResponseEntity<HealthResponse> health() {
        return ResponseEntity.ok().header("X-Gatekeeper-Service", "smart-gateway-service").body(
                new HealthResponse(serviceName, serviceDescription, "UP"));
    }
}
