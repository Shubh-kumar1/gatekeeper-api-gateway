package io.github.shubhkumar1.gatekeeper.analytics;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AccessEventConsumer {
    @Document("gateway_access_events")
    public record AccessEvent(@Id String eventId, Long organizationId, String routeId, String method,
                              int status, String outcome, long durationMs, Instant occurredAt) {}

    private final MongoTemplate mongo;
    private final ObjectMapper json;

    public AccessEventConsumer(MongoTemplate mongo, ObjectMapper json) {
        this.mongo = mongo;
        this.json = json;
    }

    @KafkaListener(topics = "${gateway.kafka.access-topic:gateway-access-events}",
            groupId = "gatekeeper-analytics")
    public void record(String message) {
        var event = json.readValue(message, AccessEvent.class);
        if (event.eventId() == null) throw new IllegalArgumentException("Access event ID is required");
        mongo.save(event);
    }
}
