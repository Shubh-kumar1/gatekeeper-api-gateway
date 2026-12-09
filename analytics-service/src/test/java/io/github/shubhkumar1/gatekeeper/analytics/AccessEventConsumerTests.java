package io.github.shubhkumar1.gatekeeper.analytics;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class AccessEventConsumerTests {
    @Test
    void writesRepeatedDeliveryWithTheSameMongoDocumentId() {
        var mongo = mock(MongoTemplate.class);
        var consumer = new AccessEventConsumer(mongo, JsonMapper.builder().build());
        String message = """
                {"eventId":"evt-42","organizationId":7,"routeId":"orders","method":"POST",
                 "status":201,"outcome":"REPLAYED","durationMs":12,"occurredAt":"2026-12-09T12:00:00Z"}
                """;
        consumer.record(message);
        consumer.record(message);
        verify(mongo, times(2)).save(new AccessEventConsumer.AccessEvent("evt-42", 7L, "orders",
                "POST", 201, "REPLAYED", 12, Instant.parse("2026-12-09T12:00:00Z")));
    }
}
