package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.model.CompiledRoute;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Service;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RouteRegistry {

    private volatile long refreshed;
    public boolean fresh() {
        return refreshed != 0 && System.nanoTime() - refreshed < java.time.Duration.ofSeconds(100).toNanos();
    }
    private final UpstreamProxy proxy;

    public RouteRegistry(UpstreamProxy proxy) { this.proxy = proxy; }

    private final PathPatternParser parser = new PathPatternParser();

    private final AtomicReference<List<CompiledRoute>> routes =
            new AtomicReference<List<CompiledRoute>>(Collections.<CompiledRoute>emptyList());

    public void replaceAll(List<GatewayRoute> gatewayRoutes) {
        List<CompiledRoute> compiledRoutes = new ArrayList<CompiledRoute>();

        if(gatewayRoutes != null) {
            for(GatewayRoute route : gatewayRoutes) {
                PathPattern pattern = parser.parse(route.getPathPattern());

                compiledRoutes.add(new CompiledRoute(route, pattern,
                        sourcePrefix(route.getPathPattern())));
            }
        }

        Collections.sort(compiledRoutes, new Comparator<CompiledRoute>() {
            @Override
            public int compare(CompiledRoute first, CompiledRoute second) {
                return PathPattern.SPECIFICITY_COMPARATOR.compare(
                        first.getPathPattern(), second.getPathPattern());
            }
        });

        routes.set(Collections.unmodifiableList(compiledRoutes));
        proxy.retain(compiledRoutes);
        refreshed = System.nanoTime();
    }

    public Optional<CompiledRoute> find(String requestPath) {
        PathContainer path = PathContainer.parsePath(requestPath);

        for(CompiledRoute route : routes.get()) {
            if(route.getPathPattern().matches(path)) {
                return Optional.of(route);
            }
        }
        return Optional.empty();
    }

    private String sourcePrefix(String pathPattern) {
        if(pathPattern.endsWith("/**")) {
            return pathPattern.substring(0, pathPattern.length() - 3);
        }
        return pathPattern;
    }
}
