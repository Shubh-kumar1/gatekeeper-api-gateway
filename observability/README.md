# Local observability

Run the Java services on the same host as the monitoring tools. Use loopback only.
The Docker release uses its own namespace. The host Prometheus config here targets native Java.

1. For the local 300 MiB Zipkin heap set MEM_MAX_SPANS=6000 before startup.
   This bounds in-memory history during the performance drill. The default capacity
   exhausted this heap under load. Use persistent trace storage for longer retention.
   Start Zipkin 3.5.1 on 127.0.0.1 port 9411. Set OTEL_TRACES_EXPORTER=zipkin,
   OTEL_EXPORTER_ZIPKIN_ENDPOINT=http://127.0.0.1:9411/api/v2/spans,
   OTEL_METRICS_EXPORTER=none and OTEL_LOGS_EXPORTER=none. Set OTEL_SERVICE_NAME
   separately per process. Add -javaagent:/path/to/opentelemetry-javaagent-2.20.1.jar
   before -jar for the gateway and analytics service. Set GATEKEEPER_LOG_FORMAT=ecs.
2. Run demo/TimeService.java 18103 with the same agent and service name clock-service.
   Add 1=http://127.0.0.1:18103 to the allowlist for tenant 1 and create a GET route
   /edge-tools/clock to /v1/time. Replace the ID and slug for other tenants.
3. Set GATEWAY_HISTORY_URI on management to a read-only MongoDB URI pointing at the
   analytics database. Index gateway_access_events by {organizationId:1,occurredAt:-1}
   for the rolling 24-hour status aggregation. Missing configuration disables this endpoint.
4. Check http://127.0.0.1:19090/actuator/health/readiness and /actuator/prometheus.
   Readiness covers Redis and a route refresh within 100 seconds. Kafka availability
   is independent of request serving. Keep the refresh period below this threshold.
5. From the repository root run prometheus --config.file=observability/prometheus.yml
   --web.listen-address=127.0.0.1:9090 --storage.tsdb.retention.time=7d.
   Check /alerts. Rules evaluate locally. Configure Alertmanager separately for notifications.
6. Set GF_PATHS_PROVISIONING to the absolute observability/provisioning directory,
   GK_DASHBOARDS to the absolute observability/dashboards directory and
   GF_SERVER_HTTP_ADDR=127.0.0.1. Run grafana server from its installation directory.
   Open /d/gatekeeper on port 3000. Use a private administrator password.
7. Run node demo/recovery.cjs 18101 against the recovery fixture described in the root README.
   Inspect retries, blocked calls and latency in Grafana. Trace links in the loopback console
   open Zipkin. Metrics count matched requests only. Histograms are estimates. MongoDB
   counts stored Kafka events, including earlier restarts. Zipkin memory storage resets on exit.

These operator tools can contain data across tenants. Keep them private, restrict access,
redact sensitive URL parameters before export and set retention and sampling before deployment.
