# Gateway capacity and recovery

Measured on 14 December 2026 (IST), release f77b255. See [individual k6 summaries](results/). Each number describes one local run. Size a deployment with representative upstream latency, authenticated traffic, payloads, TLS, network hops and separate load generators.

## Batched persistent writes

[Six local k6 summaries](batched/) from December 14, 2026. Same uncached catalog route, Redis appendfsync always and tracing. Concurrent callers wait for one shared sorted-set write or individual disk fallback. The first caller collects a batch for a nominal 3 ms, up to 64 records. Scheduling can extend that delay. The recent requests view buffers up to 4096 rows and flushes every 50 ms. Its best-effort feed can lose rows on crash or overflow. Monitor gatekeeper_traffic_dropped_total. The durable analytics path is separate.

At 1,000 requests/s the 30-second comparison reduced p95 from 109 to 19.01 ms and missed starts from 223 to zero. Errors increased from 24 to 31, narrowly missing the 0.1% target. The 60-second repeat passed with 28 errors and p95 of 19 ms. The five-minute repeat had 299,828 successes, 172 HTTP 503s, zero missed starts, p95 of 18.09 ms and p99 of 20.73 ms. No 30-minute batched test was performed. At 400/s p95 worsened from 6.11 to 24 ms. Do not extrapolate to production traffic.

To reproduce, use the same fixture setup below and run performance/load.js with k6, MODE=forward and a unique RESULT path per run. Use RPS=400, 600, 800 and 1000 with SECONDS_PER_STAGE=30, then 1000 with 60 and 300 seconds. For dashboard comparisons copy the persistent and batched JSON files into one directory and pass it to performance/live.cjs.

## Persistent outbox comparison

December 14, 2026 · build 50eb309 · [k6 reports](persistent/). Run `node performance/live.cjs performance/persistent` to compare with the Phase 5 results on port 18400. The host Redis-compatible server used AOF and appendfsync always. The new build also enqueues each access event synchronously and delivers batches to Kafka. The stack restarted before testing. This comparison cannot isolate fsync cost.

| Target/s | Duration | Earlier p95 ms | New p95 ms | New failed | New missed |
|---:|---:|---:|---:|---:|---:|
| 200 | 30 min | 3.05 | 4.48 | 765 | 1,095 |
| 400 | 30 s | 2.08 | 6.11 | 0 | 0 |
| 600 | 30 s | 2.00 | 10 | 54 | 61 |
| 1,000 | 30 s | 2.12 | 109 | 24 | 223 |
| 1,250 | 25 s | 3 | 118 | 71 | 5,262 |

The highest passing short step was 400/s versus 1,500/s previously. The ramp stopped at 1,250/s when combined failures and missed starts exceeded 5% of attempts. The 200/s sustained test had 358,141 successful calls, 765 HTTP 503s and p99 of 45 ms. It failed the budget. No passing sustained rate was established. The gateway reported 495,688 accepted and Kafka-acknowledged events for the session, with zero remaining and zero enqueue failures.

## What was measured

Windows, i5-12450HX, 12 logical processors and about 12 GB RAM. A single Java gateway, k6 2.4.0, Node catalog, local Redis-compatible Memurai, Kafka, MongoDB, PostgreSQL and observability services shared the laptop. HTTP over loopback, warm connections, tiny catalog JSON. The primary test forwards GET /edge-tools/bench to port 18303 /products without route authentication, response cache or quota. The Redis policy lookup and asynchronous event publication remain enabled. A successful HTTP check does not guarantee downstream event delivery.

k6 schedules constant arrivals with up to 60–100 virtual users. Success requires HTTP 200, the blue release marker, a gateway request ID and no cache HIT. The direct comparison skips the gateway. Latency measures the client round trip including failed calls. The first five summaries use a millisecond wall clock. Later summaries also retain the fractional HTTP duration as a lower bound. A dropped iteration never started. A failed attempt started but failed validation.

The forwarding budget is p95 below 50 ms, fewer than 0.1% failed attempts and zero dropped starts. Green rows on the [local monitor](http://127.0.0.1:18400/) meet all three. The chart samples all gateway routes. Completed rows use only the selected k6 traffic.

## Findings

| Target req/s | Duration | Valid | Failed | Missed starts | p95 ms |
|---:|---:|---:|---:|---:|---:|
| 200 | 30 min repeat | 359,997 | 3 | 0 | 3.05 |
| 1,000 | 30 s | 30,001 | 0 | 0 | 2.12 |
| 1,250 | 25 s | 31,238 | 13 | 0 | 3 |
| 1,500 | 25 s | 37,478 | 23 | 0 | 3 |
| 2,000 | 25 s | 47,521 | 710 | 1,770 | 27 |

The highest short target within budget was 1,500/s. At 2,000/s both the generator and gateway showed overload. Only 200/s was tested for 30 minutes. The uninterrupted repeat had three HTTP 503s, p99 of 4.00 ms and a maximum of 107 ms.

Windows recorded a lid or button sleep event during run 19. It missed 45,770 starts and failed 2,973 requests. A restart attempt during route refresh returned 404 and was stopped before recording a summary. Run 20 began after verifying the active route.

The initial 400/s run failed with 168 HTTP 503 responses, 337 missed starts and p95 of 87 ms. The route bulkhead rejected excess work. Zipkin exhausted its 300 MiB heap during the initial ramp and traces were lost. Runs 06–08 overlapped instability and recovery. After restarting Zipkin with MEM_MAX_SPANS=6000 and four active processors, warm runs improved. Multiple conditions changed, so this does not establish a single cause.

A separate cache run served 8,998 hits in 9,000 requests. A one-shot 500-worker burst returned 343 valid responses, 155 HTTP 503s and two connection errors. Burst throughput cannot be treated as sustained capacity.

## Reproduce on a dedicated local stack

Use Node 24, Java 21, PowerShell 7 and k6. Start the native services, including the blue catalog on 18303, tenant 1 with prefix edge-tools, management on 18300, the gateway on 18301 and its Prometheus endpoint on 19390. Allow the catalog upstream. Supply BENCH_TENANT_TOKEN in the process environment. Reserve the four bench routes for testing. They generate real traffic and analytics records.

```powershell
node performance/fixtures.cjs
$results = Join-Path $env:TEMP ("gk-" + [guid]::NewGuid())
New-Item -ItemType Directory $results
Start-Process node -ArgumentList @('performance/live.cjs', ('"' + $results + '"')) -WindowStyle Hidden
# Wait for a route refresh before starting the ramp
pwsh -File performance/run.ps1 -Results $results
pwsh -File performance/run.ps1 -Results $results -Burst
pwsh -File performance/run.ps1 -Results $results -Soak
```

The runner uses uniform 30-second steps and stops ramping on overload. The recorded exploratory runs used 25–40 seconds and included repeats after recovery. Use -K6 to specify a binary path. To browse archived results separately, stop the existing monitor and run `node performance/live.cjs performance/results`.

## Recovery checks

- Run `mvn -f smart-gateway-service/pom.xml test` with GK_REDIS_IT set to local for a dedicated local Redis or container for Docker. The CI job uses Testcontainers. Local verification used Memurai.
- Set JAVA_HOME, REPLICA_JAR (gateway executable jar), TEST_DIR (private log directory) and GATEKEEPER_GATEWAY_PASSWORD. Run `node performance/replica.cjs` while the benchmark routes are active. Reserve ports 18401 and 19401–19403. Allow a minute between rate tests.
- With Redis unreachable the isolated replica returned 503. With Kafka unreachable forwarding continued with 200 but the async event failed on the benchmark release. Current builds retain the event for retry. Restarting with reachable dependencies restored forwarding. This checks dependency isolation and restart, not durable delivery.
- Across two gateway processes, 50 concurrent requests produced 10 accepted and 40 limited. Of 40 simultaneous writes sharing a key, one forwarded and 39 received pending conflicts. A later retry replayed the response. Changing the payload produced 409.
- With local management writes paused and PGPASSWORD set for the gatekeeper role, run `pwsh -File performance/restore.ps1`. PostgreSQL 18 restored the dump into a disposable loopback cluster on 19405. All 11 table counts matched. This checks restore and counts only.
- Finish with `node performance/fixtures.cjs disable` using a fresh tenant token. Keep tokens, logs and database backups outside the repository.

[Two-replica failover and load results](ha/README.md)
