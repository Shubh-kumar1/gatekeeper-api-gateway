package io.github.shubhkumar1.gatekeeper.management.release;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("releases")
@RequestMapping("/console/api")
public class ReleaseController {
    public record Change(long expectedRevision, String destination) {}
    public record Instance(String name, String ordersUrl, Long revision) {}
    private final ReleaseStore store;
    private final List<String> gateways;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build();

    public ReleaseController(ReleaseStore store, @Value("${gatekeeper.instances}") List<String> gateways) {
        this.store = store;
        this.gateways = gateways;
    }

    @GetMapping("/csrf")
    public String csrf(CsrfToken token) { return token.getToken(); }

    @GetMapping("/releases")
    public List<ReleaseStore.Release> history() { return store.history(); }

    @GetMapping("/current")
    public ReleaseStore.Release current() { return store.current(); }

    @PostMapping("/releases")
    public ReleaseStore.Release publish(@RequestBody Change change) {
        return store.publish(change.expectedRevision(), change.destination(), false);
    }

    @PostMapping("/rollback")
    public ReleaseStore.Release rollback(@RequestBody Change change) {
        return store.publish(change.expectedRevision(), null, true);
    }

    @GetMapping("/instances")
    public List<Instance> instances() {
        return java.util.stream.IntStream.range(0, gateways.size()).mapToObj(this::probe).toList();
    }

    private Instance probe(int index) {
        String base = gateways.get(index);
        Long revision = null;
        var request = HttpRequest.newBuilder(URI.create(base + "/applied-revision")).timeout(Duration.ofMillis(600)).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) revision = Long.valueOf(response.body().trim());
        } catch (java.io.IOException | NumberFormatException unavailable) {
            // An unavailable instance has no confirmed revision.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return new Instance("gateway-0" + (index + 1), base + "/api/orders", revision);
    }
}
