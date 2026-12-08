# GateKeeper API Gateway

A Java 21 and Spring Boot backend with separate gateway, API management, and analytics services. The release console runs as a local opt-in profile for the Orders route.

## Run the release console

On Windows, with JDK 21 and Maven on PATH, run this from the repository root:

```powershell
./demo/Start-Releases.ps1
```

Open [the release console](http://127.0.0.1:18881/console/index.html). The script builds the management and gateway modules, starts the Orders fixtures and two independent gateway instances, and stops them on Ctrl+C. Startup logs and the H2 database are stored under `.gatekeeper/`.

1. Select **orders-v2** and publish. Each gateway independently polls the current release and applies its destination.
2. Open each gateway link. Its JSON identifies the upstream service, and its `X-Route-Revision` response header identifies the applied configuration.
3. Roll back. A new revision restores the previous destination. The console reads each gateway's revision over HTTP and marks an unreachable gateway as unavailable.
4. Restart with the same working directory. The release history is stored on disk.

The management API appends revisions in SQL. Writes include an expected revision. Two writers using the same revision cannot both succeed. The console uses a Spring Security CSRF token for writes. This profile binds to loopback and is intended for local use. Gateway instances keep their last applied route if management becomes unavailable.

## Service entry points

| Component | Local port | Purpose |
| --- | --- | --- |
| API management | 18881 | Console and release API under `/console/api` |
| Smart gateway instances | 18880, 18882 | `GET /api/orders`, `GET /applied-revision` |
| Orders fixtures | 18901, 18902 | Local upstreams used to verify forwarding |
| Analytics starter | 8082 | Separate service with a health endpoint |

Run `mvn test` in each service directory. The management tests exercise concurrent publication and append-only rollback. The standard service starters also expose `GET /health`.

With the stack running, execute `./demo/Test-Releases.ps1` to publish a release, verify the upstream response from both gateways, roll back, and verify both responses again.
