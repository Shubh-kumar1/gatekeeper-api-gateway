package io.github.shubhkumar1.gatekeeper.gateway.release;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@Profile("releases")
@EnableScheduling
public class OrdersGateway {
    public record Route(long revision, String destination) {}
    private volatile Route applied;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
    private final ObjectMapper json;
    private final URI current;
    private final Map<String, URI> destinations;

    public OrdersGateway(ObjectMapper json, @Value("${gatekeeper.control}") String control,
            @Value("${gatekeeper.orders-v1}") URI first, @Value("${gatekeeper.orders-v2}") URI second) {
        this.json = json;
        current = URI.create(control + "/console/api/current");
        destinations = Map.of("orders-v1", first, "orders-v2", second);
    }

    @Scheduled(fixedDelayString = "${gatekeeper.refresh-ms:2000}")
    public void refresh() throws InterruptedException {
        try {
            var response = fetch(current);
            if (response.statusCode() != 200) return;
            var node = json.readTree(response.body());
            var next = new Route(node.path("revision").asLong(), node.path("destination").asString());
            if (destinations.containsKey(next.destination()) && (applied == null || next.revision() > applied.revision()))
                applied = next;
        } catch (java.io.IOException unavailable) {
            // Keep serving the last configuration while the control plane is offline.
        }
    }

    @GetMapping("/applied-revision")
    public long revision() { return route().revision(); }

    @GetMapping(value = "/api/orders", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> orders() throws InterruptedException {
        Route selected = route();
        try {
            var response = fetch(destinations.get(selected.destination()));
            return ResponseEntity.status(response.statusCode()).header("X-Route-Revision", Long.toString(selected.revision()))
                    .contentType(MediaType.APPLICATION_JSON).body(response.body());
        } catch (java.io.IOException unavailable) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Orders service unavailable");
        }
    }

    private Route route() {
        var selected = applied;
        if (selected == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Loading route");
        return selected;
    }

    private HttpResponse<String> fetch(URI uri) throws java.io.IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(2)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
