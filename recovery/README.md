# Kafka access event recovery

Every gateway response that reaches the access publisher writes a JSON event to a Redis sorted set before returning. The key is `gk:outbox:v1:<namespace>:<topic>`. All replicas of one deployment should use the same GATEKEEPER_OUTBOX_NAMESPACE (default `default`) and topic. Drain the queue before changing either setting.

A worker leases up to 256 events atomically using Redis server time. Leases expire after 15 seconds. The worker removes only Kafka-acknowledged records and backs off after failure. A replica can reclaim expired leases after a crash. Kafka producer idempotence and acks=all are enabled. The existing analytics consumer saves by event ID, so a retry after a missing acknowledgment writes to the same MongoDB document. Analytics errors that exhaust retries go to the access topic with suffix .DLT.

## Operating limits

Delivery is at least once after successful enqueue, subject to Redis retention and successful broker recovery. There is no distributed transaction with the upstream. Redis failure can lose an event and adds latency to the request path. Events can arrive out of order. The queue has no automatic expiry or cap. Size Redis for the outage window and monitor memory. Compose uses a persistent volume, no eviction and AOF every second. A crash can lose recent writes. For an existing Redis installation, migrate and verify data before enabling AOF or replacing its volume. The local demo uses the host Redis configuration.

Watch gatekeeper_outbox_pending (shared queue, take the maximum across replicas), gatekeeper_outbox_retries_total, gatekeeper_outbox_enqueue_failures_total and gatekeeper_outbox_delivered_total in Prometheus. Investigate any enqueue failure. For a growing backlog, verify Redis space, broker reachability, topic permissions and producer errors. Restore connectivity and confirm the queue drains. Kafka acknowledgment precedes MongoDB storage. Also check consumer lag and the dead-letter topic. The local broker has one replica. Use replicated services for production. On Windows the local broker hit a file lock during log compaction. Running with log cleaning disabled is a temporary drill workaround that can increase disk usage.

## Local recovery dashboard

Use the native development stack with management on 18300, catalog on 18303, local Redis on 6379, Kafka on 19092, analytics consuming gateway-access-events, and MongoDB on 27019 with database gatekeeper_analytics. Tenant 1 must have an enabled catalog route at /edge-tools/catalog. Reserve 18401, 19401, 19403 and 18406. The drill creates real events.

1. Build the Java 21 gateway with `mvn -f smart-gateway-service/pom.xml clean package`. Set GK_REDIS_IT=local for the Redis tests or container for Testcontainers.
2. Provide JAVA_HOME, GATEKEEPER_GATEWAY_PASSWORD, REPLICA_JAR (absolute executable jar path), REDIS_CLI (absolute Redis CLI path) and TEST_DIR (private runtime directory). Set MONGO_CP to the compiled verifier directory and the MongoDB sync driver, core and BSON jars on the Java classpath.
3. Run `javac -cp "$env:MONGO_CP" -d "$env:TEST_DIR" recovery/Verify.java` in PowerShell with TEST_DIR included on MONGO_CP.
4. Run `node recovery/demo.cjs` using Node 24. Open [the local monitor](http://127.0.0.1:18406/). A run starts automatically. Use **Run outage test** to repeat it.

The isolated gateway uses an unreachable Kafka port and a separate Redis namespace. The drill verifies six successful HTTP responses, a retry counter increase, six entries after process termination and zero matching MongoDB records. It restarts the replica with the real broker, checks that the queue drains and verifies all six IDs in MongoDB. It stops only its own replica. A failed run keeps pending records for the next recovery attempt.
