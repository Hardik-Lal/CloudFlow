# Kubernetes autoscaling (CloudFlow 2.0, feature 4)

For environments that deploy to Kubernetes, CloudFlow manages a **HorizontalPodAutoscaler**
(`autoscaling/v2`). The user sets minimum and maximum replicas and a CPU target; Kubernetes adds
replicas when the average CPU is above the target and removes them after a 60-second calm period.

## What CloudFlow does

| Step | Detail |
| --- | --- |
| Policy | `autoscaling_policies`: min 1–20, max ≥ min, CPU target 10–95 % (memory optional). |
| Apply | HPA `cf-hpa-<environmentId>` targets the environment's current Kubernetes Deployment. Each CloudFlow deployment creates a new Deployment, so the HPA is re-targeted when a deployment succeeds. |
| CPU requests | HPAs measure utilization against the *request*; containers without a CPU limit get a default request of 100m. |
| Sync | Every 15 s CloudFlow reads the HPA (current/desired replicas, CPU, conditions) and records changes in `scaling_events` (shown as a chart and history). |
| Errors | Explained, not hidden: Docker target, Kubernetes disabled, no running deployment, metrics-server not reporting. |
| Disable | Deletes the HPA and scales back to 1 replica. |
| RBAC | `DEPLOYMENT_TRIGGER`; Production needs `DEPLOYMENT_TRIGGER_PRODUCTION`. Audited (`AUTOSCALING_UPDATED`, `_DISABLED`). |
| Agent | `scale_service` ("scale staging between 2 and 4 replicas") proposes the same change and waits for approval. |

## Trying it locally

```bash
cd infrastructure
# in .env: CLOUDFLOW_KUBERNETES_ENABLED=true
POSTGRES_PORT=5433 docker compose --profile kubernetes up -d
```

Set the environment's target to Kubernetes (Configuration tab), deploy, open **Autoscaling**, set
1–4 replicas at 50 %. Generate load with the demo app's `/work?ms=500` endpoint
(`hey -z 60s http://localhost:<port>/work?ms=200`) and watch replicas rise, then fall after the load
stops. k3s ships metrics-server, which the HPA needs.

## Tests

`AutoscalingIntegrationTest` (Docker target refused with a reason, validation, HPA applied to the
running workload, scaling recorded from HPA status, disable, waiting without a deployment, viewer
denied). The HPA calls are mocked; `Fabric8HpaOperations` is the real implementation.
