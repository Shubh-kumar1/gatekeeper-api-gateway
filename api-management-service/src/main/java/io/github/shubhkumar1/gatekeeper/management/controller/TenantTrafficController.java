package io.github.shubhkumar1.gatekeeper.management.controller;

import io.github.shubhkumar1.gatekeeper.management.service.TenantContext;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
public class TenantTrafficController {
    private final TenantContext tenants;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final String gatewayOrigin;

    public TenantTrafficController(TenantContext tenants, StringRedisTemplate redis, ObjectMapper json,
            @Value("${gateway.public-origin}") String gatewayOrigin) {
        this.tenants = tenants;
        this.redis = redis;
        this.json = json;
        this.gatewayOrigin = gatewayOrigin;
    }

    public record ConsoleSettings(String organization, String gatewayOrigin) {}

    @GetMapping("/api/tenant/console")
    public ConsoleSettings settings() {
        return new ConsoleSettings(tenants.getOrganization().getName(), gatewayOrigin);
    }

    @GetMapping("/api/tenant/traffic")
    public ResponseEntity<List<JsonNode>> traffic() {
        Long tenantId = tenants.getOrganization().getId();
        try {
            var rows = redis.opsForList().range("gateway:traffic:" + tenantId, 0, 999);
            List<JsonNode> result = rows == null ? List.of() : rows.stream().map(json::readTree).toList();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
        } catch (DataAccessException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Traffic store unavailable");
        }
    }
}
