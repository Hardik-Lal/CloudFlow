# Canary deployments (CloudFlow 2.0, feature 3)

A canary runs the new version next to the stable one and sends it a growing share of real traffic
(default 10 % → 50 % → 100 %). At each stage CloudFlow measures the canary and promotes it only if
it behaves; otherwise all traffic returns to the stable version automatically.

## How traffic is split

k3s runs without an ingress controller, so CloudFlow adds its own **edge router** (Traefik v3,
`edge` service in compose). Traefik polls `GET /api/v1/internal/edge/config` (token protected)
every 2 seconds and gets, for every environment, a *weighted* service:

```
<project>-<env>.localhost:8088 ──► env-<id>   (weighted)
                                    ├─ env-<id>-stable  weight 90 ──► running version
                                    └─ env-<id>-canary  weight 10 ──► new version
```

Traefik exports `traefik_service_requests_total` and `traefik_service_request_duration_seconds`
per child service (the router listens on `EDGE_PORT`, default 8088; set it to e.g. 8090 when
another program holds 8088), which Prometheus scrapes every 5 s. This gives separate error rates and latency
for stable and canary. CloudFlow checks through the Traefik API that the new weights are really
applied before it starts measuring a stage.

## Decision rules (`CanaryGate`)

| Check | Default | On failure |
| --- | --- | --- |
| Container running, no restarts | — | abort |
| Error rate (5xx / requests), once ≥ `minRequests` | ≤ 2 % | abort immediately |
| Observation window per stage | 60 s | wait |
| Requests in the window | ≥ 20 | wait, then **pause** after 5 windows |
| P95 latency | ≤ 500 ms and ≤ 2 × stable | abort |
| CPU, share of its limit | ≤ 80 % | abort |
| Prometheus unreachable 3× in a row | — | **pause** (never promote without evidence) |
| Router does not apply weights 6× in a row | — | abort |

Every decision stores its measured evidence (`canary_rollout_stages.metrics_json`) and a sentence
explaining it; an abort also stores the canary's last log lines.

## Controls

**Environment → Canary** tab: start (optional commit, stages, window, canary-only variables such as
`FAIL_RATE=0.3` to demonstrate a bad release, optional synthetic traffic), pause, resume, roll back.
Permissions: `DEPLOYMENT_TRIGGER` (Production: `DEPLOYMENT_TRIGGER_PRODUCTION`). One active rollout
per environment (database unique index).

## Demo script

1. Deploy `cloudflow-demo-app` to Staging normally.
2. Start a canary with `FAIL_RATE=0.3` and "Generate demo traffic": it aborts at 10 % with
   "Error rate 30 % is above the 2 % limit"; stable keeps serving.
3. Start a canary without variables: it walks 10 → 50 → 100 % and becomes the live version.

## Tests

`CanaryGateTest` (unit: every rule) and `CanaryIntegrationTest` (healthy promotion, faulty canary
aborted with stable still active, low traffic pause, Prometheus outage pause, routing failure
abort, request validation and one rollout at a time).
