package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.client.ManagementApiClient;
import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import org.springframework.web.client.RestClientException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry) {

        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
    }

    // Retry quickly only until the first complete snapshot. Normal refresh cadence stays unchanged.
    private boolean initialized;

    @org.springframework.scheduling.annotation.Scheduled(
            initialDelayString = "${gateway.config.startup-retry-ms:30000}",
            fixedDelayString = "${gateway.config.startup-retry-ms:30000}")
    public synchronized void retryStartup() {
        if (!initialized) refresh();
    }

    @Override
    public void run(ApplicationArguments arguments) {
        try {
            refresh();
        } catch (RestClientException unavailable) {
            if (unavailable instanceof org.springframework.web.client.HttpClientErrorException) throw unavailable;
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Management unavailable at startup. Scheduled refresh will retry.");
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${gateway.config.refresh-ms:30000}", initialDelayString = "${gateway.config.refresh-ms:30000}")
    public synchronized void refresh() {
        List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();

        routeRegistry.replaceAll(routes);
        initialized = true;
    }
}
