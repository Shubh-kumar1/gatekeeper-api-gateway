# GateKeeper API Gateway

A Java 21 and Spring Boot application for managing organizations, tenant routes, and gateway policies. The management service stores configuration in PostgreSQL. After a change commits, it publishes a Kafka notification. The gateway reloads active routes from management, matches incoming paths and methods, and enforces per-client limits in Redis.

## Run locally

You need JDK 21, Maven, a local PostgreSQL server, and Docker Compose for Kafka, Redis, and MongoDB.

1. Create the PostgreSQL database `gatekeeper_management` and make your local database user its owner. Flyway creates the tables, roles, and development accounts at startup.
2. From the repository root, start Kafka, Redis, and MongoDB with `docker compose up -d`.
3. In PowerShell, set the following environment variables for the management process. Substitute your local PostgreSQL credentials.

   ```powershell
   $env:SPRING_DATASOURCE_USERNAME = 'gatekeeper'
   $env:GATEKEEPER_DB_PASSWORD = 'your_local_postgres_password'
   $env:GATEKEEPER_JWT_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))
   mvn -f api-management-service/pom.xml spring-boot:run
   ```

4. When the management service responds at [localhost:8081/health](http://localhost:8081/health), run `mvn -f smart-gateway-service/pom.xml spring-boot:run` in another terminal. The gateway signs in and fetches the active routes before serving requests. To consume access events and save them to MongoDB, run `mvn -f analytics-service/pom.xml spring-boot:run` in a third terminal.
5. Open the [management dashboard](http://localhost:8081/). The **Platform** demo button fills the seeded development login. Create an organization, change its status to **ACTIVE**, and create a tenant administrator. Sign in as that administrator to manage routes. New installations seed only the platform and gateway service accounts.

The services bind to loopback by default. `GATEKEEPER_MANAGEMENT_URL` and `GATEKEEPER_KAFKA_SERVERS` override the gateway's local service addresses. The demo accounts are intended for local development.

## Try a route

For an organization with slug `foodfast`, create an active route with pattern `/foodfast/orders/**`, method `GET`, and one request per minute. Set a target URL and prefix in the route form. Send requests to the **gateway** on port 8080. The dashboard runs on port 8081.

| Request | Expected result |
| --- | --- |
| An unmatched path | 404 |
| POST to the GET-only route after configuration refresh | 405 with an Allow header |
| First GET in a fresh rate-limit window | Upstream status and response |
| Second GET from the same client within the window | 429 with a Retry-After header |

The gateway forwards the request to the configured target, applies header rules, and returns the upstream response. An unreachable upstream produces 502 and a timeout produces 504.

For POST routes with idempotency enabled, send a unique `Idempotency-Key` per operation. A retry with the same key and request can replay the stored response for up to 24 hours, with `Idempotency-Replayed: true`. A changed request or a request still in progress returns 409. An ambiguous upstream failure also keeps the key reserved for that window. Requests are rate-limited before replay.

The analytics service reads `gateway-access-events` from Kafka and stores each event by its ID in the `gatekeeper_analytics.gateway_access_events` MongoDB collection. Events include route, HTTP status, outcome, and duration. Delivery from the gateway is best effort. Configure a different database with `GATEKEEPER_MONGODB_URI`.

To see request counts and average gateway latency per route and outcome, open the Mongo shell with `docker compose exec mongodb mongosh gatekeeper_analytics` and run:

```javascript
db.gateway_access_events.aggregate([
  { $group: {
      _id: { tenant: "$organizationId", route: "$routeId", outcome: "$outcome" },
      requests: { $sum: 1 },
      averageLatencyMs: { $avg: "$durationMs" }
  } },
  { $sort: { requests: -1 } }
])
```

### Time service example

With Java 21 installed, run `java demo/TimeService.java` from the repository root to start the upstream on loopback port 18083. For the `edge-tools` tenant, register an active GET route with path `/edge-tools/time`, target base URL `http://127.0.0.1:18083`, target path `/v1/time`, a 3000 ms timeout, and a limit of two requests per minute. Start Redis on port 6379 before enabling the limit. Send three GET requests from the same client within 60 seconds. The first two reach the upstream. The third returns HTTP 429 with `X-RateLimit-Remaining: 0` and a `Retry-After` delay in seconds.

With the route loaded, send `GET /edge-tools/time?zone=Asia/Kolkata` from the console route tester. The response includes the current local time and the `X-Upstream-Service: time-service` header. Omitting the zone selects UTC.

## Local live traffic console

The React dashboard at `http://127.0.0.1:5177` reads the most recent 1,000 completed requests from the running gateway. The gateway keeps these records in memory until restart. It records the method, path without query parameters, upstream host, status and elapsed time. Tester requests also show browser timings, headers and bodies in the sending tab.

1. Start the management service and set `GATEKEEPER_MANAGEMENT_URL` for the gateway to its address. The frontend management proxy defaults to `http://127.0.0.1:18082`. Set `GK_MANAGEMENT` if management runs on another port.
2. Set `GK_CONSOLE_KEY` to a random secret of at least 32 characters in the gateway process. Start the gateway with `--gatekeeper.console.enabled=true` on its default loopback address. Set the same key in `frontend/.env.local` as `GK_CONSOLE_KEY=your-local-secret`. Vite uses this value server-side. This console is for a local operator and displays traffic across the gateway.
3. From `frontend`, run `npm ci` and `npm run dev`. The gateway proxy defaults to `http://127.0.0.1:8080`. Set `GK_GATEWAY` if necessary.
4. Open **Route tester**, leave the method and path at **GET /health**, and choose **Send request**. Inspect the response, then open **Requests**. Requests sent directly to port 8080 also appear on the next dashboard refresh.

## Follow the implementation

| Part | Checkpoint |
| --- | --- |
| 1 | [Three service starters](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/2f4f035) |
| 2 | [Service and database setup](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/754f2cf) |
| 3 | [Organization management and auditing](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/286a252) |
| 4 | [Tenant route management and dashboard](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/6ebc59b) |
| 5 | [Configuration loading and Kafka](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/3d54bc9) |
| 6 | [Gateway matching and rate limiting](https://github.com/Shubh-kumar1/gatekeeper-api-gateway/commit/a28376c) |

Run `mvn test` in each service directory. Management tests apply the Flyway migrations to H2 in PostgreSQL compatibility mode. Gateway tests exercise the handler with a local registry and an isolated management client.
