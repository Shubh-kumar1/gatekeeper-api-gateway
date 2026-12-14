package io.github.shubhkumar1.gatekeeper.management.controller;

import io.github.shubhkumar1.gatekeeper.management.dto.responseDto.HealthResponse;
import io.github.shubhkumar1.gatekeeper.management.service.HealthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/health")
public class HealthController {

    public final HealthService healthService;

    public HealthController(HealthService healthService) {
        this.healthService = healthService;
    }

    @GetMapping
    public ResponseEntity<HealthResponse> health() {
        String dbStatus = healthService.getHealth();
        return ResponseEntity.ok().header("X-Gatekeeper-Service", "api-management-service").body(
                new HealthResponse("UP", dbStatus, LocalDateTime.now()));
    }
}
