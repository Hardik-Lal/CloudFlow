# Cloud cost optimization (CloudFlow 2.0, feature 5)

CloudFlow estimates what each running environment and preview would cost on a cloud provider, and
points out where capacity is reserved but not used. **These are modeled estimates, not bills**; the
UI says so next to every number.

## The model

```
monthly CPU     = vCPU limit × replicas × USD per vCPU-hour × 730 h
monthly memory  = GB limit   × replicas × USD per GB-hour   × 730 h
monthly storage = GB volume  × USD per GB-month
```

Prices come from `cloud_pricing_rates`, a versioned catalog seeded with AWS us-east-1 Fargate-style
rates (0.04048 USD/vCPU-h, 0.004445 USD/GB-h, 0.08 USD/GB-month, effective 2026-01-01). Every
calculation stores one row per resource in `resource_cost_records` with the rate id and the
assumptions used (e.g. "No CPU limit set: assumed 0.25 vCPU"), so each number can be reproduced.

## Recommendations

| Type | Rule (needs ≥ 24 h of samples) | Saving range |
| --- | --- | --- |
| CPU right-sizing | P95 CPU < 20 % of the limit | high: size for 2 × P95; low: 1.5 × peak |
| Memory right-sizing | P95 memory < 25 % of the limit | high: 1.5 × P95; low: 1.3 × peak (check OOM first) |
| Idle preview | no activity for 24 h, or past expiry | its whole monthly estimate |
| Replica review | autoscaler holds min > 1 replicas at < half its CPU target | ½–1 replica |

Usage comes from Prometheus (`cloudflow_app_cpu_usage_percent`, `cloudflow_app_memory_usage_bytes`,
7-day window). A recommendation stores its evidence and formula. Recalculation refreshes open ones,
resolves those whose condition disappeared, and does not re-raise one a person dismissed in the last
7 days.

## Review, not automation

Accept or dismiss (with a note) is audited (`COST_RECOMMENDATION_ACCEPTED` / `_DISMISSED`).
Accepting an idle-preview recommendation removes the preview; accepting right-sizing records the
decision, and the limit is changed in the environment's Configuration through the normal deploy
controls. **Explain** asks the AI service to reword the evidence; it is told to use only the given
numbers and its answer is rejected if it invents any. Without an OpenAI key a rule-based
explanation is used (`explanationMode: RULES`).

## API

`GET /organizations/{id}/costs/summary`, `GET /projects/{id}/costs`,
`POST /projects/{id}/costs/recalculate`, `GET /projects/{id}/cost-recommendations`,
`POST /cost-recommendations/{id}/review` `{decision: ACCEPT|DISMISS, note?}`,
`POST /cost-recommendations/{id}/explain`.

## Tests

`CostCalculationTest` (hand-checked dataset: 2 × (1 vCPU, 2 GB) + 10 GB = 72.88 USD/month; rule
thresholds), `CostIntegrationTest` (estimate from the seeded catalog, recommendations from usage,
no duplicates on recalculation, rules explanation, review permissions, dismissed not re-raised),
`ai-service/tests/test_costs.py`.
