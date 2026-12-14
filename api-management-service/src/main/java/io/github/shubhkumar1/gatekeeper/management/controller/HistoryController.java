package io.github.shubhkumar1.gatekeeper.management.controller;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import io.github.shubhkumar1.gatekeeper.management.service.TenantContext;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import static com.mongodb.client.model.Aggregates.*;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Accumulators.*;

@org.springframework.context.annotation.Profile("!renderfree")
@RestController
@ConditionalOnProperty(name = "gateway.history.uri")
class HistoryController {
    private final TenantContext tenants;
    private final MongoClient client;
    private final MongoCollection<Document> events;

    HistoryController(TenantContext tenants, @Value("${gateway.history.uri}") String uri) {
        this.tenants = tenants;
        var address = new ConnectionString(uri);
        client = MongoClients.create(MongoClientSettings.builder().applyConnectionString(address)
                .timeout(3, TimeUnit.SECONDS).build());
        events = client.getDatabase(java.util.Objects.requireNonNull(address.getDatabase()))
                .getCollection("gateway_access_events");
    }

    @PreDestroy void close() { client.close(); }

    @GetMapping("/api/tenant/history")
    ResponseEntity<List<Document>> history() {
        Long tenant = tenants.getOrganization().getId();
        try {
            var rows = events.aggregate(List.of(
                    match(and(eq("organizationId", tenant),
                            gte("occurredAt", Date.from(Instant.now().minusSeconds(86400))))),
                    group("$status", sum("count", 1)), sort(new Document("_id", 1))))
                    .into(new ArrayList<Document>());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
        } catch (MongoException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "History unavailable");
        }
    }
}
