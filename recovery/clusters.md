# Local dependency failover

These destructive tests create fresh services on reserved loopback ports. They stop only their own child processes and remove their temporary databases. Run on an isolated development host with Python 3.11+, Java 21 and assertions enabled.

## Redis Sentinel

Set REDIS_BIN to the directory containing redis-server.exe and redis-cli.exe. Reserve 19601 through 19607. Run `python recovery/cluster.py redis`. One primary, one replica and three Sentinel processes form a temporary cluster with a two-vote quorum. The test waits for replication and Sentinel discovery, kills the primary, checks consensus on the new endpoint and verifies both old and new data.

For the full gateway test also set JAVA_HOME and GATEWAY_CHECK_JAR to the JDK folder and absolute path to the packaged smart gateway respectively. Use the normal development values for GATEKEEPER_MANAGEMENT_URL, GATEKEEPER_GATEWAY_PASSWORD, GATEKEEPER_KAFKA_SERVERS and GATEKEEPER_ALLOWED_UPSTREAMS. Clear SPRING_DATA_REDIS_URL, GATEKEEPER_SPOOL_DIR and external Redis credentials in this test process. The management service must expose tenant 1's /edge-tools/catalog with the blue catalog upstream. The disposable gateway must return UP from /readyz and successfully forward a request both before and after promotion. The test checks the newly promoted primary receives the dashboard record.

For deployments using Sentinel, configure both management-env and gateway-env with SPRING_PROFILES_ACTIVE=prod,sentinel, SPRING_DATA_REDIS_SENTINEL_MASTER set to the monitored name, and SPRING_DATA_REDIS_SENTINEL_NODES set to the comma-separated Sentinel endpoints. Provide Redis and Sentinel auth secrets through the environment. Omit standalone URL settings. For a managed primary endpoint use the default prod profile instead. Sentinel replication is asynchronous. An acknowledged write can still be missing after promotion.

## Kafka

Provide JAVA_HOME and BROKER_CP (the complete Kafka server classpath, including the Windows compatibility classes produced by windows-broker.ps1). Reserve ports 19701–19703 and 19711–19713. Run `python recovery/cluster.py kafka`. This starts three Kafka 4.2.1 KRaft nodes, each hosting a broker and controller. Quorum.java creates a test topic, waits for three in-sync replicas, writes with acks=all, identifies the partition leader and asks the supervisor to terminate that JVM. With minimum ISR 2 it must acknowledge the next write and read both records in order.

Measured on one Windows host on December 14, 2026. The Redis-only promotion check took 3.49 seconds. The Kafka test took 10.46 seconds from leader termination through verification. Those intervals include client verification. These tests do not model a regional failure or deploy persistent infrastructure.
