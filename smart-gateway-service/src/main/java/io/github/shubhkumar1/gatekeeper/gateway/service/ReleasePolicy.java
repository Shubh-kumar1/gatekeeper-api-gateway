package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.model.CompiledRoute;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.*;
import org.springframework.stereotype.Component;

@Component
final class ReleasePolicy {
    private final StringRedisTemplate redis;
    ReleasePolicy(StringRedisTemplate redis) { this.redis = redis; }

    // All keys for a tenant share one Redis Cluster slot.
    private static final DefaultRedisScript<List> PICK = new DefaultRedisScript<>("""
        local limit=tonumber(redis.call('GET',KEYS[2]) or '0')
        if limit>0 then
          local used=redis.call('INCR',KEYS[3])
          if used==1 then redis.call('EXPIRE',KEYS[3],60) end
          if used>limit then return {'quota',tostring(redis.call('TTL',KEYS[3]))} end
        end
        local key=KEYS[1]
        if redis.call('HGET',key,'version')~=ARGV[1] then return {'default'} end
        local w=tonumber(redis.call('HGET',key,'weight'))
        local n=redis.call('HINCRBY',key,'total',1)
        local color='blue'
        if (n*w)%100 < w then color='green' end
        redis.call('HINCRBY',key,color,1)
        return {color,redis.call('HGET',key,'revision'),redis.call('HGET',key,'ttl'),redis.call('HGET',key,'target')}
        """, List.class);

    private static final DefaultRedisScript<Long> REPORT = new DefaultRedisScript<>("""
        local key=KEYS[1]
        if redis.call('HGET',key,'revision')~=ARGV[1] then return 0 end
        if ARGV[2]=='hit' then return redis.call('HINCRBY',key,'hits',1) end
        if redis.call('HGET',key,'weight')=='0' then return 0 end
        if ARGV[2]=='ok' then redis.call('HSET',key,'streak',0) return 0 end
        redis.call('HINCRBY',key,'errors',1)
        if redis.call('HINCRBY',key,'streak',1)>=3 then
          redis.call('HSET',key,'weight',0,'state','ROLLED_BACK','revision',ARGV[3])
          return 1
        end
        return 0
        """, Long.class);

    ResponseEntity<byte[]> dispatch(CompiledRoute compiled, HttpServletRequest request, byte[] body,
                                    Function<String,ResponseEntity<byte[]>> forward) {
        var route = compiled.getGatewayRoute();
        if (route.getId()==null) return forward.apply(route.getTargetBaseUrl());
        String root = "release:{" + route.getOrganizationId() + "}:";
        String key = root + route.getId();
        List<?> choice;
        try {
            choice = redis.execute(PICK, List.of(key,root+"quota",root+"used"),String.valueOf(route.getConfigurationVersion()));
        } catch (DataAccessException unavailable) {
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,"Traffic policy unavailable","POLICY_UNAVAILABLE");
        }
        String color = (String) choice.getFirst();
        if ("quota".equals(color)) {
            request.setAttribute("release.retry",choice.get(1));
            throw new GatewayPolicyException(HttpStatus.TOO_MANY_REQUESTS,"Tenant quota reached","TENANT_QUOTA");
        }
        if ("default".equals(color)) return forward.apply(route.getTargetBaseUrl());
        String revision = (String) choice.get(1);
        int ttl = Integer.parseInt((String)choice.get(2));
        boolean green = "green".equals(color);
        String target = green ? (String)choice.get(3) : route.getTargetBaseUrl();
        request.setAttribute("release.color",color);
        String cache = key + ":" + revision + ":" + color;
        boolean eligible = ttl>0 && body.length==0 && request.getMethod().equals("GET")
                && request.getRequestURI().equals(route.getPathPattern()) && request.getQueryString()==null
                && route.getHeaderRules().isEmpty() && publicRequest(request);
        request.setAttribute("release.cache",eligible ? "MISS" : "BYPASS");
        if (eligible) {
            try {
                String value = redis.opsForValue().get(cache);
                if (value!=null) {
                    request.setAttribute("release.cache","HIT");
                    request.setAttribute(io.github.shubhkumar1.gatekeeper.gateway.event.LocalTrafficMonitor.ATTEMPTS,0);
                    report(key,revision,"hit");
                    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                            .cacheControl(CacheControl.noStore()).body(Base64.getDecoder().decode(value));
                }
            } catch (DataAccessException | IllegalArgumentException ignored) { /* Cache miss */ }
        }
        ResponseEntity<byte[]> response;
        try {
            response = forward.apply(target);
        } catch (GatewayPolicyException failure) {
            if (green && failure.getStatus().is5xxServerError() && !"CIRCUIT_OPEN".equals(failure.getOutcome()))
                report(key,revision,"error");
            throw failure;
        }
        if (green) report(key,revision,response.getStatusCode().is5xxServerError() ? "error" : "ok");
        if (eligible && cacheable(response)) {
            try {
                redis.opsForValue().set(cache,Base64.getEncoder().encodeToString(response.getBody()),Duration.ofSeconds(ttl));
            } catch (DataAccessException ignored) { /* Return the upstream response */ }
        }
        return response;
    }

    private void report(String key, String revision, String result) {
        try {
            redis.execute(REPORT,List.of(key),revision,result,UUID.randomUUID().toString());
        } catch (DataAccessException failure) {
            org.slf4j.LoggerFactory.getLogger(ReleasePolicy.class).warn("Release feedback unavailable for {}",key);
        }
    }

    private boolean publicRequest(HttpServletRequest request) {
        for (var name : Collections.list(request.getHeaderNames())) {
            if (!Set.of("accept","accept-encoding","connection","host","user-agent","accept-language",
                    "sec-fetch-site","sec-fetch-mode","sec-fetch-dest","origin","referer","sec-ch-ua",
                    "sec-ch-ua-mobile","sec-ch-ua-platform").contains(name.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    static boolean cacheable(ResponseEntity<byte[]> response) {
        var headers = response.getHeaders();
        return response.getStatusCode().value()==200 && response.getBody()!=null && response.getBody().length<=65536
                && MediaType.APPLICATION_JSON.equals(headers.getContentType())
                && headers.getOrEmpty("X-GateKeeper-Cache").equals(List.of("public"))
                && !headers.containsHeader("Cache-Control") && !headers.containsHeader("Set-Cookie")
                && !headers.containsHeader("Vary") && !headers.containsHeader("Content-Encoding");
    }
}
