package io.github.shubhkumar1.gatekeeper.gateway.service;

import io.github.shubhkumar1.gatekeeper.gateway.dto.GatewayRoute;
import io.github.shubhkumar1.gatekeeper.gateway.exception.GatewayPolicyException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.github.shubhkumar1.gatekeeper.gateway.event.AccessEventPublisher;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="GK_REDIS_IT", matches="container|local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RedisRaceTests {
    private GenericContainer<?> container;
    private final LettuceConnectionFactory[] connections = new LettuceConnectionFactory[2];
    private final StringRedisTemplate[] clients = new StringRedisTemplate[2];

    @BeforeAll void connect() {
        String host = "127.0.0.1";
        int port = 6379;
        if ("container".equals(System.getenv("GK_REDIS_IT"))) {
            container = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
            container.start();
            host = container.getHost();
            port = container.getMappedPort(6379);
        }
        for (int i=0; i<2; i++) {
            connections[i] = new LettuceConnectionFactory(host, port);
            connections[i].afterPropertiesSet();
            clients[i] = new StringRedisTemplate(connections[i]);
        }
    }

    @AfterAll void close() {
        for (var c : connections) if (c!=null) c.destroy();
        if (container!=null) container.stop();
    }

    private int race(IntPredicate operation) throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            List<Future<Boolean>> calls = IntStream.range(0,40).mapToObj(i -> workers.submit(()->{
                start.await();
                return operation.test(i%2);
            })).toList();
            start.countDown();
            int count=0;
            for (var call : calls) if (call.get(15,TimeUnit.SECONDS)) count++;
            return count;
        }
    }


    @Test @SuppressWarnings("unchecked")
    void outboxSurvivesFailureAndReclaimsExpiredLease(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        KafkaTemplate<String,String> kafka = mock(KafkaTemplate.class);
        String namespace = UUID.randomUUID().toString();
        String key = "gk:outbox:v1:" + namespace + ":test";
        var metrics = new SimpleMeterRegistry();
        var first = new AccessEventPublisher(kafka,new ObjectMapper(),clients[0],metrics,"test",namespace,dir.toString());
        var second = new AccessEventPublisher(kafka,new ObjectMapper(),clients[1],metrics,"test",namespace,dir.toString());
        var queue = clients[0].opsForZSet();
        try {
            var offline = new AccessEventPublisher(kafka,new ObjectMapper(),mock(StringRedisTemplate.class),
                    metrics,"test",namespace,dir.toString());
            offline.publish(null,"GET",200,"OK",3);
            assertEquals(1.0,metrics.counter("gatekeeper.outbox.spooled").count());
            first.publish(null,"GET",503,"BUSY",7);
            when(kafka.send(eq("test"),anyString(),anyString()))
                .thenReturn(CompletableFuture.completedFuture(null))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("offline")))
                .thenReturn(CompletableFuture.completedFuture(null));
            assertThrows(RuntimeException.class,()->ReflectionTestUtils.invokeMethod(first,"drain"));
            assertEquals(1.0,metrics.counter("gatekeeper.outbox.restored").count());
            assertEquals(1L,queue.zCard(key));
            ReflectionTestUtils.invokeMethod(second,"drain");
            verify(kafka,times(2)).send(eq("test"),anyString(),anyString());
            String retained = queue.range(key,0,0).iterator().next();
            queue.add(key,retained,0);
            ReflectionTestUtils.invokeMethod(second,"drain");
            verify(kafka,times(2)).send(eq("test"),anyString(),eq(retained));
            assertEquals(0L,queue.zCard(key));
            assertEquals(2.0,metrics.counter("gatekeeper.outbox.delivered").count());
        } finally {
            clients[0].delete(key);
        }
    }

    @Test @SuppressWarnings("unchecked")
    void concurrentEnqueuesRetainEveryEvent(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var namespace = UUID.randomUUID().toString();
        var key = "gk:outbox:v1:" + namespace + ":test";
        var metrics = new SimpleMeterRegistry();
        var publisher = new AccessEventPublisher(mock(KafkaTemplate.class), new ObjectMapper(),
                clients[0], metrics, "test", namespace, dir.toString());
        try {
            assertEquals(40, race(i -> {
                publisher.publish(null, "GET", 200, "OK", 1);
                return true;
            }));
            assertEquals(40L, clients[1].opsForZSet().zCard(key));
            assertEquals(40.0, metrics.counter("gatekeeper.outbox.accepted").count());
            assertEquals(0.0, metrics.counter("gatekeeper.outbox.spooled").count());
        } finally {
            clients[0].delete(key);
        }
    }

    @Test void sharedBudgetIsExact() throws Exception {
        var services = List.of(new RateLimitService(clients[0]),new RateLimitService(clients[1]));
        var route = new GatewayRoute();
        route.setOrganizationId(42L);
        route.setRouteId("test-"+UUID.randomUUID());
        route.setRequestsPerMinute(10);
        assertEquals(10,race(i->services.get(i).check(route,"127.0.0.1").isAllowed()));
        route.setOrganizationId(43L);
        assertTrue(services.getFirst().check(route,"127.0.0.1").isAllowed());
    }

    @Test void onlyOneWriteAcrossInstances() throws Exception {
        var json = new ObjectMapper();
        var services = List.of(new IdempotencyService(clients[0],json),new IdempotencyService(clients[1],json));
        var route = new GatewayRoute();
        route.setOrganizationId(42L);
        route.setId(72L);
        route.setIdempotencyEnabled(true);
        String key = UUID.randomUUID().toString();
        var calls = new AtomicInteger();
        var request = new MockHttpServletRequest("POST","/reserve");
        request.addHeader("Idempotency-Key",key);
        assertEquals(1,race(i->{
            var req = new MockHttpServletRequest("POST","/reserve");
            req.addHeader("Idempotency-Key",key);
            try {
                var result = services.get(i).execute(route,req,new byte[]{1},()->{
                    calls.incrementAndGet();
                    return ResponseEntity.ok(new byte[]{2});
                });
                assertArrayEquals(new byte[]{2},result.getBody());
                return !result.getHeaders().containsHeader("Idempotency-Replayed");
            } catch(GatewayPolicyException conflict) {
                assertEquals("IDEMPOTENCY_PENDING",conflict.getOutcome());
                return false;
            }
        }));
        assertEquals(1,calls.get());
        var replay=services.getFirst().execute(route,request,new byte[]{1},()->fail("duplicate write"));
        assertEquals("true",replay.getHeaders().getFirst("Idempotency-Replayed"));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(GatewayPolicyException.class,()->
                services.getLast().execute(route,request,new byte[]{3},()->fail("unexpected write"))).getOutcome());
    }
}
