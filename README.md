# GateKeeper API Gateway

[Redis Sentinel and Kafka quorum recovery](recovery/clusters.md)

[Watch the 55-second failover recording](docs/failover.mp4) · [Architecture and ER diagrams](docs/architecture.md) · [Management OpenAPI](docs/openapi.yaml) · [Kubernetes deployment](deploy/README.md)

**Measured locally** — 299,828 successful requests out of 300,000 over five minutes at 1,000 requests/s, with 18.09 ms p95. The two-replica [failure tests](performance/ha/README.md) cover crash recovery and a rolling restart. Kubernetes resources were validated offline.

GateKeeper runs three Java 21 services. Management serves the compiled React dashboard and stores tenants, policies and audit records in PostgreSQL. The gateway forwards requests to approved upstreams, enforces Redis rate limits and handles idempotent POST retries. Analytics consumes access events from Kafka and stores them in MongoDB.

[Load test results, recovery checks and reproduction guide](performance/README.md)

[Kafka recovery and live outage drill](recovery/README.md) · [Combined Redis and Kafka failure](recovery/README.md#combined-outage)

## Self-hosted release

Use two HTTPS origins, one for the management console and one for public API traffic. Place your TLS reverse proxy in front of the application ports. Keep management on the operator network. Restrict gateway network egress to the services it should reach. Tenant-configured paths are public APIs unless the upstream enforces caller authentication.

Provide deployment secrets through your environment or secret manager. Management requires `GATEKEEPER_PLATFORM_PASSWORD` and `GATEKEEPER_GATEWAY_PASSWORD` to be distinct and at least 16 characters long. Use generated values. Set `GATEKEEPER_JWT_SECRET` to at least 32 random bytes represented as base64. Keep it stable across management replicas. The original Flyway seed migration remains in place for database compatibility. The application verifies the platform and gateway accounts against the deployment secrets.

| Environment variable | Purpose |
| --- | --- |
| `GATEKEEPER_DB_URL`, `GATEKEEPER_DB_USER`, `GATEKEEPER_DB_PASSWORD` | PostgreSQL JDBC URL, application user and password. The database must exist and the user must be able to apply Flyway migrations. |
| `GATEKEEPER_REDIS_URL` | Shared Redis connection URL for management and gateway. Configure authentication, persistence and TLS to suit the environment. |
| `GATEKEEPER_KAFKA_SERVERS` | Reachable Kafka bootstrap servers. Configure Spring Kafka security properties for your broker. |
| `GATEKEEPER_MONGODB_URI` | Authenticated MongoDB URI including the analytics database. |
| `GATEKEEPER_CONSOLE_ORIGINS` | Exact comma-separated origins permitted to call the gateway from a browser. |
| `GATEKEEPER_PUBLIC_GATEWAY_ORIGIN` | Browser-reachable HTTP(S) gateway origin. Use HTTPS for a hosted console. |
| `GATEKEEPER_ALLOWED_UPSTREAMS` | Operator-owned comma-separated `organizationId=origin` entries. For example, `7=https://orders.internal:8443` permits only tenant 7 to forward to that origin. A tenant with no approved origin cannot forward traffic. |

With the four data services reachable from the application containers, build and start the release:

```sh
docker compose -f compose.release.yaml up --build -d
```

The release binds management to host loopback port 18082 and the gateway to 8080. The containers use the `prod` profile and run as a non-root user. Supply broker-specific TLS/SASL settings and any mounted trust material through a deployment override. The separate `compose.yaml` is a single-node development dependency stack.

For a JAR deployment, run `npm ci` and `npm run build` in `frontend` first. Run `mvn clean verify` in each service directory. The management JAR includes the React build under `static/console`. Run the JARs with `SPRING_PROFILES_ACTIVE=prod` and the service settings above. Set `GATEKEEPER_MANAGEMENT_URL` on the gateway to management's internal origin. Management defaults to port 8081 when run directly and `SERVER_PORT` overrides it.

## Sign in and route traffic

1. Open `/index.html` on the management origin. Sign in as `platform-admin` with your configured password. Create and activate an organization and provision its tenant administrator.
2. Add approved upstream origins for that organization's numeric ID to the gateway deployment. Sign in to management as the tenant administrator to register a route under the organization's slug. Set its upstream, method policy, timeout and rate limit.
3. Open `/console/index.html` and sign in as the tenant administrator. The console reads tenant-scoped metadata from `GET /api/tenant/traffic`. The server derives the organization from the signed token. Signing out or reloading clears browser response bodies and the in-memory session.
4. Send a request in **Route tester** or through the gateway from another client. The tester contacts the gateway origin directly. It does not attach management credentials. A request to a matched route appears in its tenant's live history, including policy denials.

## Local time route

Run `java demo/TimeService.java` to start a Java upstream on loopback port 18083. When the gateway runs directly on the same host and the tenant's ID is 1, approve `1=http://127.0.0.1:18083`. For a container deployment choose an upstream address reachable from that container.

Create an active GET route for the `edge-tools` organization with path `/edge-tools/time`, upstream base URL `http://127.0.0.1:18083`, target path `/v1/time`, timeout 3000 ms and a limit of two requests per minute. Send three requests for `/edge-tools/time?zone=Asia/Kolkata` from the same client within 60 seconds. The first two reach the upstream. The third returns HTTP 429 with a `Retry-After` header.

## Operations

- Redis retains the latest 1,000 metadata records per tenant and expires idle lists after 30 minutes. Dashboard metrics describe this bounded history. Query strings, headers and bodies are excluded from the shared feed. Configure Redis persistence and memory policy for the required retention and for rate-limit/idempotency guarantees.
- The gateway loads active configuration on startup, refreshes on Kafka notifications, and reconciles every 30 seconds. A failed refresh leaves the last successfully compiled route table in place. Each instance has its own registry.
- Rate limits use the immediate TCP peer's IP address. Behind a reverse proxy that can group callers into the same bucket. Configure and verify the trusted network boundary before relying on per-end-user-IP quotas.
- Access-event delivery is best effort. A bounded Kafka work queue protects request threads. The analytics consumer writes by event ID so redelivery updates the same MongoDB document. Use a durable delivery design for billing-grade accounting.
- Restrict access to application, cache, database and broker networks. Set retention, backups, restore testing, alerts, and load targets for the actual deployment. GateKeeper health endpoints identify the running services. Validate end-to-end dependencies before sending production traffic.

## Resilience and recovery drill

Each gateway process limits a tenant/route/origin to 12 concurrent forwards including retries.
Three consecutive logical failures (5xx or transport failure) open its circuit for 15 seconds.
The first caller after cooldown probes once. Success closes the circuit, failure restarts cooldown.
The console shows observed outcomes per recent path, not a cluster-wide state.
GET and HEAD can retry transport errors and 502/503/504 twice with randomized 25–50 ms
then 50–100 ms backoff inside the route deadline. Retry-After suppresses status retries.
Writes never enter the application retry loop. Redis policy checks fail closed.
Request and response limits are 10 MiB. Allow 30 seconds per shutdown phase.

Run node demo/breaker.cjs on loopback, approve http://127.0.0.1:18089 for the test tenant
and map GET /edge-tools/recovery to /health with 3000 ms timeout and 60 requests/minute.
Run node demo/recovery.cjs 18088 with your gateway port while watching Overview.
Exclude the fixture and its allowlist entry from production.

Provision a restricted analytics dead-letter topic named after the access topic with suffix
.DLT and allow the analytics producer to write there. Retryable consumer failures get
three exponential delays starting at 250 ms. Failed dead-letter sends propagate for redelivery.
Monitor backlog, fix the cause and replay validated records with original event IDs.
This does not protect events lost before Kafka accepts them.

See [local monitoring and tracing](observability/README.md) for Prometheus, Grafana, Zipkin and MongoDB history.

## Access controls

Set GATEKEEPER_KEY_ROUTES to a comma-separated list such as 1:secure-clock on every
gateway replica. Each entry uses the numeric tenant ID and exact routeId. Routes absent
from this deployment policy remain public. Coordinate route renames with the policy.
Use tenant Settings to issue a 30-day key and save the displayed value once.
Send it in X-API-Key over HTTPS. Issue a replacement before revoking an old key.
Management stores SHA-256 digests, audits issuance and revocation, and checks the route
primary key and active organization. Verification requires a reachable management API.
Keep management, gateway and monitoring endpoints on private networks.

Login requires Redis. Each 60-second window permits 10 attempts per username and
60 per peer, including successful logins. JWTs expire in 15 minutes. POST /api/auth/logout
revokes the signed token ID in PostgreSQL. Tokens from before migration V4 require login.
Use a separate signing secret per environment. Rotate by replacing GATEKEEPER_JWT_SECRET
and restarting management replicas together. Existing sessions then require login.
Store deployment secrets outside Git. Replace any credentials disclosed during development.

The tls Spring profile for management and gateway requires GATEKEEPER_TLS_STORE
(file URI of a private PKCS12 keystore) and GATEKEEPER_TLS_PASSWORD. Use a trusted
certificate covering the configured service name. Update management URL, public origin
and console origins to HTTPS. Keep Actuator on a separate loopback listener.
The base Compose file expects TLS termination at a deployment proxy. Leave
GATEKEEPER_TRUSTED_PROXIES empty for direct connections. Otherwise list exact proxy
peer addresses and configure the proxy to overwrite X-Forwarded-For with one client IP.
The gateway ignores forwarding headers from other peers. Login quotas use the immediate peer.

## Releases

Open Releases in the tenant console. Blue is the route's existing origin. Configure
GATEKEEPER_CANDIDATES on management as comma-separated tenantId:routeId=origin
entries. Include both origins in GATEKEEPER_ALLOWED_UPSTREAMS on each gateway.
All replicas must run the release-aware gateway and use the same persistent Redis
with no eviction of policy keys. Use this setup on a single trusted deployment.
If Redis cannot resolve policy, the gateway returns 503. Losing Redis data removes
tenant budgets and reverts releases to the route defaults. Avoid mixed-version fleets.

For the local example run node demo/catalog.cjs. Set CATALOG_FAILURE_FILE to a
path outside the repository before starting that process. Map GET /edge-tools/catalog
to http://127.0.0.1:18303 with prefix /products. Use candidate
1:catalog=http://127.0.0.1:18304 for organization 1. Apply 20 percent. Every fifth
eligible call goes to green. Set the split to 100 for blue-green cutover or 0 for
manual rollback. Three consecutive green upstream failures switch subsequent calls
to blue. In-flight calls finish. To exercise failure, create the marker file and
send 15 requests with ?fresh=1 at 20 percent. Remove the marker to recover the fixture.

Release counters reset on apply. Configuration updates invalidate the split and cache
when the gateway loads the new route version. Restoring a snapshot creates another
version. Tenant quotas are fixed 60-second windows shared across routes after
authorization, excluding idempotency replays. Zero disables the quota.

Caching requires a positive TTL up to 300 seconds and upstream opt-in via
X-GateKeeper-Cache: public. Only opt in invariant JSON responses. Credential headers,
queries, request bodies, route header rules, Set-Cookie, Vary, Content-Encoding
and Cache-Control disable reuse. Hits return the body with JSON type and no-store.
The cache does not replay arbitrary upstream headers. Blue and green use separate keys.
