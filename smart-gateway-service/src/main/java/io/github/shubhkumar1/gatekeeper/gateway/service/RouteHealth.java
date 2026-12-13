package io.github.shubhkumar1.gatekeeper.gateway.service;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("routeTable")
class RouteHealth implements HealthIndicator {
    private final RouteRegistry routes;
    RouteHealth(RouteRegistry routes) { this.routes = routes; }
    public Health health() {
        return (routes.fresh() ? Health.up() : Health.down()).build();
    }
}
