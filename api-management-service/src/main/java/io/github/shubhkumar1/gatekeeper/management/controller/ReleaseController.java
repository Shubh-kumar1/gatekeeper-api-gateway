package io.github.shubhkumar1.gatekeeper.management.controller;

import io.github.shubhkumar1.gatekeeper.management.service.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/tenant/releases")
public class ReleaseController {
    private final TenantContext tenants;
    private final RouteService routes;
    private final AuditService audit;
    private final StringRedisTemplate redis;
    private final Map<String,String> targets = new HashMap<>();
    private static final DefaultRedisScript<Long> APPLY = new DefaultRedisScript<>("""
            local revision = redis.call('HGET',KEYS[1],'revision') or '0'
            if revision ~= ARGV[1] then return 0 end
            redis.call('DEL',KEYS[1])
            redis.call('HSET',KEYS[1],'revision',ARGV[2],'weight',ARGV[3],'ttl',ARGV[4],
                'target',ARGV[5],'version',ARGV[6],'state',ARGV[7])
            return 1
            """, Long.class);

    public ReleaseController(TenantContext tenants, RouteService routes, AuditService audit,
            StringRedisTemplate redis, @Value("${GATEKEEPER_CANDIDATES:}") String candidates) {
        this.tenants = tenants;
        this.routes = routes;
        this.audit = audit;
        this.redis = redis;
        for (String entry : candidates.split(",")) {
            if (entry.isBlank()) continue;
            String[] pair = entry.split("=", 2);
            targets.put(pair[0].trim(), pair[1].trim());
        }
    }

    public record Change(String revision, int weight, int ttl, long version) {}
    public record Budget(int limit) {}

    @GetMapping("/{id}")
    public Map<String,Object> status(@PathVariable Long id) {
        var r = routes.findById(id);
        String root = "release:{" + r.getOrganizationId() + "}:";
        var state = redis.opsForHash().entries(root + id);
        String target = targets.getOrDefault(r.getOrganizationId() + ":" + r.getRouteId(), "");
        boolean stale = !state.isEmpty() && !String.valueOf(r.getConfigurationVersion()).equals(state.get("version"));
        return Map.of("state",state,"candidate",target,"stale",stale,"version",r.getConfigurationVersion(),
                "quota",Objects.toString(redis.opsForValue().get(root + "quota"),"0"),
                "used",Objects.toString(redis.opsForValue().get(root + "used"),"0"));
    }

    @PutMapping("/{id}")
    public Map<String,Object> apply(@PathVariable Long id, @RequestBody Change input) {
        long start = System.nanoTime();
        var org = tenants.getOrganization();
        var route = routes.findById(id);
        String target = targets.getOrDefault(org.getId() + ":" + route.getRouteId(), "");
        if (input.version() != route.getConfigurationVersion()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (input.weight()<0 || input.weight()>100 || input.ttl()<0 || input.ttl()>300 ||
                (input.weight()>0 && (target.isBlank() || target.equals(route.getTargetBaseUrl()))))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String key = "release:{" + org.getId() + "}:" + id;
        String state = input.weight()==0 ? "BLUE" : input.weight()==100 ? "GREEN" : "CANARY";
        if (!Long.valueOf(1).equals(redis.execute(APPLY,List.of(key),input.revision(),UUID.randomUUID().toString(),
                String.valueOf(input.weight()),String.valueOf(input.ttl()),target,String.valueOf(input.version()),state)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Release changed. Reload first.");
        audit.record(org,"TRAFFIC_CHANGED","API_ROUTE",route.getRouteId(),start,
                state + " green=" + input.weight() + "% cache=" + input.ttl() + "s");
        return status(id);
    }

    @PutMapping("/quota")
    public Budget quota(@RequestBody Budget budget) {
        long start = System.nanoTime();
        var org = tenants.getOrganization();
        if (budget.limit()<0 || budget.limit()>10000000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        redis.opsForValue().set("release:{" + org.getId() + "}:quota",String.valueOf(budget.limit()));
        audit.record(org,"QUOTA_CHANGED","ORGANIZATION",org.getId().toString(),start,"rpm=" + budget.limit());
        return budget;
    }
}
