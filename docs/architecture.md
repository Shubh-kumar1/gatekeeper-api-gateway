# GateKeeper design and interview guide

```mermaid
flowchart LR
  Operator --> Console[React console]
  Console --> Management
  Management --> PostgreSQL
  Management -->|change notification| Kafka
  Client --> LB[Load balancer]
  LB --> A[Gateway A]
  LB --> B[Gateway B]
  A & B -->|route configuration| Management
  A & B -->|policy and event outbox| Redis
  A & B -->|permitted calls| Upstream
  A & B -->|Redis write failure| Disk[Per-replica spool]
  Disk -->|recovery| Redis
  Redis -->|gateway publisher| Kafka
  Kafka --> Analytics --> MongoDB
  Management -->|history| MongoDB
```

## Management database

```mermaid
erDiagram
  organizations ||--o{ api_routes : owns
  organizations o|--o{ management_users : scopes
  roles ||--o{ management_users : grants
  api_routes ||--o{ route_allowed_methods : permits
  api_routes ||--o{ route_header_rules : applies
  api_routes ||--o{ tenant_api_keys : protects
  organizations ||--o{ tenant_api_keys : issues
  organizations ||--o{ route_configuration_versions : versions
  organizations ||--o{ control_plane_audit_records : records
```

## Decisions and trade-offs

**Why share policy state?** Independent per-process rate limits would multiply a tenant's effective allowance. An atomic Redis operation shares the budget. The two-process test admitted ten of fifty calls and rejected forty. If Redis is unavailable, protected requests return 503 to avoid bypassing policy.

**How do you prevent duplicate writes?** A shared Redis claim ties an idempotency key to a fingerprint. A pending claim returns a conflict. Completed matching requests can replay the stored response. Changing the Host header between replicas once broke replay. The local proxy now supplies a stable host. An unknown upstream outcome still needs reconciliation.

**What survives a broker outage?** A leased event stays queued until Kafka acknowledges it. A crash can cause redelivery. Analytics uses the event ID as the MongoDB ID. Disk fallback protects against simultaneous Redis failure while the volume remains intact. None of these operations is a distributed transaction with the upstream.

**Why batch?** Several concurrent HTTP handlers wait for a single durable Redis write. The five-minute 1,000/s run achieved 18.09 ms p95 and 172 errors in 300,000 attempts. Batching increased latency at low concurrency. The recent dashboard feed is best effort and separate from durable events.

**What does the HA result prove?** The two JVMs share a laptop and data services. One rolling restart had no failed requests at 50/s. A crash at 300/s caused some failures. At 3,000/s offered load the generator missed 7,856 starts. Quote the observed peak separately from a sustainable throughput guarantee.

**What would you verify before production?** Exercise a node loss with replicas on independent hosts. Confirm rescheduling with volumes, Redis primary promotion, Kafka leader election and restore from an off-cluster backup. Measure end-to-end latency, failed attempts and missed starts under authenticated TLS traffic.
