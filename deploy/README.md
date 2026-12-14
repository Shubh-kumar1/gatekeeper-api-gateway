# Portable Kubernetes release

[Redis Sentinel and Kafka quorum recovery](../recovery/clusters.md)

Offline target is Kubernetes 1.32 with a default storage class. The manifests use local image names and an invalid DNS suffix deliberately. No infrastructure is provisioned. Run `pip install pyyaml kubernetes-validate openapi-spec-validator` followed by `python deploy/check.py`. Use `kubectl kustomize deploy` to inspect the combined manifests.

## Before rollout

1. Build each image from the repository root with `docker build --build-arg SERVICE=smart-gateway-service -t gatekeeper/gateway:local .`. Repeat for api-management-service as management and analytics-service as analytics. Load images into local nodes or supply immutable registry digests to the manual deployment workflow.
2. Prepare a dedicated namespace with metrics-server, a TLS ingress controller, default storage and registry pull access. Create gateway-tls for the actual hostname. Enable HTTPS redirection on the controller. Only the gateway is routed externally. Keep management private, for example through a TLS operator proxy. Configure network policy for permitted upstreams and infrastructure.
3. Create separate secrets matching the keys under each service's environment block in [Compose](../compose.release.yaml). Name them management-env, gateway-env and analytics-env. Use GATEWAY_HISTORY_URI for management history. Use the same gateway password on both sides. Keep production JWT and bootstrap secrets stable. Enforce required key routes. Do not commit env files. Configure backup-env with PGHOST, PGPORT, PGDATABASE, PGUSER, PGPASSWORD and appropriate PostgreSQL TLS settings.
4. Supply a persistent Redis primary endpoint with automatic failover, AOF and no eviction. Configure three Kafka brokers via GATEKEEPER_KAFKA_SERVERS. Precreate gateway-configuration-events, gateway-access-events and gateway-access-events.DLT with replication factor 3 and minimum in-sync replicas 2 before startup. Application defaults create single-replica topics. Provide PostgreSQL and MongoDB endpoints. This stack expects external data services. Test failover separately.
5. Use a protected production GitHub environment with a scoped KUBE_CONFIG_BASE64 secret and mandatory reviewers. Trigger Deploy approved images only after release CI passes. The job validates against the server and applies the release. Check each rollout and send a known request. If a rollout fails, inspect pod events and reapply known-good digests after checking migration compatibility.

## Operations

Gateway replicas have separate retained volumes and configuration groups. CPU autoscaling adds replicas up to eight. Scale-down is disabled to avoid orphaned disk records. Check spool files, pending events, replica health and consumer lag before manually reducing replicas. Keep sufficient capacity for a disruption. Validate /readyz on the gateway before admitting traffic.

The 02:15 UTC PostgreSQL job verifies the archive listing before renaming each dump. Set encrypted storage, monitor capacity, copy verified backups off-cluster and establish retention before enabling it long term. The job never deletes old backups. Run the isolated restore drill after schema changes. Monitor CronJob failures. The [alert rules](../observability/alerts.yml) require Prometheus scraping. Grafana can query that Prometheus source. Configure a notification receiver separately.
