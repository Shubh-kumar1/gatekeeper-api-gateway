package io.github.shubhkumar1.gatekeeper.gateway.client;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.dto.LoginRequest;
import io.github.shubhkumar1.gatekeeper.gateway.dto.LoginResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.List;

@Component
public class ManagementApiClient {

    private final RestClient restClient;
    private final String username;
    private final String password;
    private volatile String token;
    private Instant expiresAt;

    public ManagementApiClient(@Value("${management.api.base-url}") String baseUrl,
                               @Value("${management.api.username}") String username,
                               @Value("${management.api.password}") String password) {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.username = username;
        this.password = password;
    }

    public List<GatewayRoute> fetchActiveRoutes() {
        ensureToken();
        try {
            return requestRoutes();
        }
        catch(HttpClientErrorException exception) {
            if(exception.getStatusCode() != HttpStatus.UNAUTHORIZED) {
                throw exception;
            }
            authenticate();
            return requestRoutes();
        }
    }

    private synchronized void ensureToken() {
        if(token == null || expiresAt == null ||
                Instant.now().plusSeconds(30).isAfter(expiresAt)) {
            authenticate();
        }
    }

    private synchronized void authenticate() {
        LoginResponse response = restClient.post()
                .uri("/api/auth/login")
                .body(new LoginRequest(username, password))
                .retrieve()
                .body(LoginResponse.class);

        if(response == null || response.getToken() == null ||
                !"GATEWAY_SERVICE".equals(response.getRole())) {
            throw new IllegalStateException("API Management did not return a GATEWAY_SERVICE token");
        }

        token = response.getToken();
        expiresAt = Instant.now().plusSeconds(response.getExpiresInSeconds());
    }

    public boolean accepts(GatewayRoute route, String digest) {
        ensureToken();
        return Boolean.TRUE.equals(restClient.post().uri("/api/gateway/verify-key")
                .header("Authorization", "Bearer " + token)
                .body(java.util.Map.of("tenant", route.getOrganizationId(), "route", route.getId(), "digest", digest))
                .retrieve().body(Boolean.class));
    }

    private List<GatewayRoute> requestRoutes() {
        return restClient.get()
                .uri("/api/gateway/routes")
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<List<GatewayRoute>>() { });
    }
}
