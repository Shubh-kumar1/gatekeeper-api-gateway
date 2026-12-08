package io.github.shubhkumar1.gatekeeper.management.release;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:release-tests;DB_CLOSE_DELAY=-1")
@ActiveProfiles("releases")
class ReleaseStoreTests {
    @Autowired ReleaseStore store;

    @Test
    void oneConcurrentPublishWinsAndRollbackAppendsARevision() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> publish = () -> {
            start.await();
            try {
                store.publish(1, "orders-v2", false);
                return 200;
            } catch (ResponseStatusException conflict) {
                return conflict.getStatusCode().value();
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(publish);
            var second = executor.submit(publish);
            start.countDown();
            assertEquals(List.of(200, 409), java.util.stream.Stream.of(first.get(), second.get()).sorted().toList());
        }
        assertEquals("orders-v2", store.current().destination());
        assertEquals("orders-v1", store.publish(2, null, true).destination());
        assertEquals(List.of("Rollback", "Published", "Initial release"),
                store.history().stream().map(ReleaseStore.Release::action).toList());
        assertEquals(3, store.current().revision());
    }
}
