package io.github.shubhkumar1.gatekeeper.gateway.event;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AccessEventPublisher {
    private static final Logger LOG = LoggerFactory.getLogger(AccessEventPublisher.class);

    public record AccessEvent(String eventId, Long organizationId, String routeId, String method,
                              int status, String outcome, long durationMs, Instant occurredAt) {}

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final String topic;

    public AccessEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper json,
                                @Value("${gateway.kafka.access-topic:gateway-access-events}") String topic) {
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    @org.springframework.scheduling.annotation.Async("accessEventExecutor")
    public void publish(GatewayRoute route, String method, int status, String outcome, long durationMs) {
        var event = new AccessEvent(UUID.randomUUID().toString(), route == null ? null : route.getOrganizationId(),
                route == null ? null : route.getRouteId(), method, status, outcome, durationMs, Instant.now());
        try {
            kafka.send(topic, event.eventId(), json.writeValueAsString(event))
                    .whenComplete((result, failure) -> {
                        if (failure != null) LOG.warn("Could not publish gateway access event {}", event.eventId());
                    });
        } catch (RuntimeException failure) {
            LOG.warn("Could not publish gateway access event {}", event.eventId());
        }
    }
}
