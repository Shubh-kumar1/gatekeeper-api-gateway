# Kafka access event recovery

[Redis Sentinel and Kafka quorum recovery](clusters.md)

Every gateway response that reaches the access publisher writes a JSON event to a Redis sorted set before returning. The key is `gk:outbox:v1:<namespace>:<topic>`. All replicas of one deployment should use the same GATEKEEPER_OUTBOX_NAMESPACE (default `default`) and topic. Drain the queue before changing either setting.

A worker leases up to 256 events atomically using Redis server time. Leases expire after 15 seconds. The worker removes only Kafka-acknowledged records and backs off after failure. A replica can reclaim expired leases after a crash. Kafka producer idempotence and acks=all are enabled. The existing analytics consumer saves by event ID, so a retry after a missing acknowledgment writes to the same MongoDB document. Analytics errors that exhaust retries go to the access topic with suffix .DLT.

## Operating limits

Delivery is at least once after successful enqueue, subject to Redis retention and successful broker recovery. There is no distributed transaction with the upstream. Redis failure adds latency. The gateway synchronously saves each failed enqueue on local disk, then retries after Redis reconnects. Loss remains possible if both writes fail or the local volume disappears. Events can arrive out of order. The queue has no automatic expiry or cap. Size Redis for the outage window and monitor memory. Compose uses a persistent volume, no eviction and AOF with a sync on each write. A crash can lose recent writes. For an existing Redis installation, migrate and verify data before enabling AOF or replacing its volume. The local demo uses the host Redis configuration.

Watch gatekeeper_outbox_pending (shared queue, take the maximum across replicas), gatekeeper_outbox_retries_total, gatekeeper_outbox_enqueue_failures_total and gatekeeper_outbox_delivered_total in Prometheus. Investigate any enqueue failure. For a growing backlog, verify Redis space, broker reachability, topic permissions and producer errors. Restore connectivity and confirm the queue drains. Kafka acknowledgment precedes MongoDB storage. Also check consumer lag and the dead-letter topic. The local broker has one replica. Use replicated services for production. On Windows the local broker hit a file lock during log compaction. The Windows instructions below keep cleaning enabled.

## Local recovery dashboard

Use the native development stack with management on 18300, catalog on 18303, local Redis on 6379, Kafka on 19092, analytics consuming gateway-access-events, and MongoDB on 27019 with database gatekeeper_analytics. Tenant 1 must have an enabled catalog route at /edge-tools/catalog. Reserve 18401, 19401, 19403 and 18406. The drill creates real events.

1. Build the Java 21 gateway with `mvn -f smart-gateway-service/pom.xml clean package`. Set GK_REDIS_IT=local for the Redis tests or container for Testcontainers.
2. Provide JAVA_HOME, GATEKEEPER_GATEWAY_PASSWORD, REPLICA_JAR (absolute executable jar path), REDIS_CLI (absolute Redis CLI path) and TEST_DIR (private runtime directory). Set MONGO_CP to the compiled verifier directory and the MongoDB sync driver, core and BSON jars on the Java classpath.
3. Run `javac -cp "$env:MONGO_CP" -d "$env:TEST_DIR" recovery/Verify.java` in PowerShell with TEST_DIR included on MONGO_CP.
4. Run `node recovery/demo.cjs` using Node 24. Open [the local monitor](http://127.0.0.1:18406/). A run starts automatically. Use **Run outage test** to repeat it.

The isolated gateway uses an unreachable Kafka port and a separate Redis namespace. The drill verifies six successful HTTP responses, a retry counter increase, six entries after process termination and zero matching MongoDB records. It restarts the replica with the real broker, checks that the queue drains and verifies all six IDs in MongoDB. It stops only its own replica. A failed run keeps pending records for the next recovery attempt.

## Combined outage

[Local test dashboard](http://127.0.0.1:18408/) · Choose **Run outage test**. Each run starts a private Kafka cluster, Redis-compatible server, analytics process and gateway replica. It stops only processes created by the drill. It writes real test records to the local analytics database and retains a separate drill directory for diagnosis (about 25 MB per run).

On 14 December 2026 the second complete local run returned HTTP 200 before the outage. With both processes stopped the replica failed readiness and refused three catalog requests with 503. All three event IDs appeared on disk. Redis restarted, recovered a marker from its append-only file and accepted all three events. The gateway returned HTTP 200 again while Kafka was still offline. After Kafka restarted the monitor found the same three 503 IDs in MongoDB. Both queues were empty. The gateway stayed running throughout. The drill restores dependencies explicitly. Reconnection and event replay are automatic.

### Storage

Use a private, writable persistent directory per gateway replica for GATEKEEPER_SPOOL_DIR (default ./data/outbox). Keep the directory, namespace and topic stable on restart. The publisher syncs the temporary file, atomically renames it and removes the JSON file only after Redis accepts it. An interrupted write can leave a temporary file. Monitor disk usage, Redis capacity and the counters gatekeeper_outbox_spooled_total and gatekeeper_outbox_restored_total. Inspect the logs for restoration failures. Recover local files before retiring a volume. Do not blindly resend client requests. Only analytics events are retried.

Back up existing Redis data first. On a live server enable appendfsync always and appendonly yes with CONFIG SET, wait for the initial rewrite to finish and verify aof_last_bgrewrite_status and aof_last_write_status are ok. Persist the settings with CONFIG REWRITE. Keep the entire append-only directory. The stricter fsync setting can lower throughput. Repeat benchmarks before sizing production. The development Compose stack also persists Kafka data. Migrate existing data before switching volumes.

### Windows broker

For the local Kafka 4.2.1 Maven distribution run the following from the repository root with Java 21. BrokerDir contains broker.properties and cp.txt (semicolon-separated Maven runtime classpath). Use a private absolute WorkDir. Keep the broker data backed up.

```powershell
./recovery/windows-broker.ps1 -BrokerDir $brokerDir -WorkDir $workDir
$cp = (Get-Content "$workDir/broker.cp" -Raw).Trim()
& "$env:JAVA_HOME/bin/java.exe" -Xmx320m -XX:ActiveProcessorCount=3 -cp $cp kafka.Kafka "$brokerDir/broker.properties" --override log.cleaner.enable=true
```

The Windows-only compatibility build fetches the pinned Apache Kafka storage source from Maven Central, checks its SHA-256 and compiles a local AbstractIndex override. It unmaps the index under Kafka's locks before renaming it, then remaps and restores the position. The original jars remain intact. This is a local modification, not an Apache release. Do not apply it to a different version or the Linux containers. The local broker successfully cleaned the previously locked 100 MB offsets segment. Use a supported, replicated deployment for production.

### Start the combined drill

Follow the local dashboard setup above, with TEST_DIR equal to WorkDir. Also set REDIS_SERVER to the Memurai executable and ANALYTICS_JAR to the executable analytics jar. Recompile Verify.java. Run `node recovery/dual.cjs` with Node 24. Reserve loopback ports 18408–18410, 19410, 19479 and 19492–19493. The first test starts automatically. Each test uses a new cluster ID and dedicated directories. Main gateway traffic stays on port 18301.
