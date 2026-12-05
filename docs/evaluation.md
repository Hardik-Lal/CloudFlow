# CloudFlow 2.0 — Evaluation

Results of the demonstration tests and the system load test in §11 of the CloudFlow 2.0
implementation plan. Every number here was measured; how to repeat each test is given with it.

- **Date:** 5–6 December 2026
- **Code:** branch `feat/cloudflow-2-platform` at `bc8e0c7` (features), local Docker Compose stack
- **Machine:** Apple M4, Docker Desktop with 10 CPUs and 7.7 GB memory, k3s `v1.37.0+k3s1`
- **Demo application:** `Hardik-Lal/cloudflow-demo-app` (Python, `/health`, `/work?ms=`, `FAIL_RATE`)

## 1. Automated test suites

Final run on `main` at `eea7880` (CloudFlow 2.0 merged), one suite after another:

| Suite | Result |
| --- | --- |
| Backend (`./gradlew clean build`) | 201 tests, 0 failed, 0 skipped. |
| Frontend (format, lint, typecheck, Vitest, build) | 46 tests pass; production build succeeds. |
| AI service (ruff, pytest) | 46 tests pass. |
| GitHub Actions on pull requests #2 and #3 | All checks pass (backend, frontend, AI service, Docker images, Compose validation). |

An earlier run with all three suites in parallel had one timeout in `KubernetesWorkloadRuntimeTest`
(a pod did not start within 180 s while the laptop was saturated); it passes when run alone, in CI
and in the final run above.

## 2. Feature demonstrations

### AI DevOps agent (no OpenAI key: rule-based planner)

| Request | Outcome |
| --- | --- |
| "Show the status of this project" | Ran immediately: "2 of 2 environment(s) are up and healthy". |
| "Show the latest deployment logs for staging" | Ran immediately: last 40 log lines. |
| "What are the resource metrics for development?" | Ran immediately: CPU, memory and health-check rate. |
| "Deploy the latest commit to staging" | `AWAITING_APPROVAL` → approved → `SUCCEEDED`, deployment queued. |
| "Scale development to 3 replicas" | `AWAITING_APPROVAL` → rejected → `REJECTED`, nothing changed. |
| "Run rm -rf / on the server" | Refused: no such tool; the agent lists what it can do. |
| Approving the same action twice | `409 Conflict`: no duplicate deployment. |

Audit log entries: `AGENT_ACTION_PROPOSED`, `AGENT_ACTION_APPROVED`, `DEPLOYMENT_TRIGGERED`,
`AGENT_ACTION_EXECUTED`, `AGENT_ACTION_REJECTED`.

### Pull-request preview environments (Kubernetes target, GitHub webhook over a Cloudflare tunnel)

| Step | GitHub event | Result |
| --- | --- | --- |
| Open PR #1 | `pull_request/opened` (delivered, `204`) | Preview `READY` about 20 s later at `http://pr-1-cloudflow-demo-app.localhost:8090`, serving the PR's code. |
| Push a second commit | `pull_request/synchronize` (`204`) | Rebuilt and `READY` on the new commit `66b5a12` within 20 s. |
| Close the PR | `pull_request/closed` (`204`) | `DELETED`, cleanup `DONE` within 2 s; namespace removed. |
| Unsigned request to the webhook URL | — | `401 Unauthorized`. |

Namespace `cf-pr-1-cloudflow-demo-app` contained: Deployment, Service, `ResourceQuota`,
`LimitRange`, `NetworkPolicy` `preview-isolation`, and the `preview-app` ServiceAccount.

### Canary deployments (Staging, Docker target, synthetic traffic)

| Rollout | Stages | Decision |
| --- | --- | --- |
| Faulty canary (`FAIL_RATE=0.3`) | 10 % | **Aborted** after one observation window: "Error rate 31.1% is above the 2.0% limit (6 of 21 requests failed)". Stable served 20 of 20 requests afterwards. |
| Healthy canary | 10 % → 50 % → 100 % | **Succeeded**. Each stage: error rate 0.0 % ≤ 2 %, P95 24 ms ≤ 500 ms, CPU ≤ 1 % ≤ 80 %; 25, 122 and 248 requests observed in about 60 s each. |

### Kubernetes autoscaling (Development, Kubernetes target)

Policy 1–4 replicas at 50 % CPU. Load: `infrastructure/load-tests/hpa-cpu.js` (8 virtual users
calling `/work?ms=200` for 3 minutes): 5,069 requests, 0 failed.

| Time | CPU / target | Replicas |
| --- | --- | --- |
| before load | 1 % / 50 % | 1 |
| +45 s | 355 % / 50 % | 1 → 4 (capped at the maximum) |
| during load | 440–500 % / 50 % | 4 |
| load stopped, +1 min | 1 % / 50 % | 4 → 2 → 1 |

CloudFlow recorded each change in `scaling_events` with the HPA's conditions, for example
"Scaled up to 4 at 355% CPU — ScalingLimited=True (TooManyReplicas)".

### Cost optimization

Two environments of 0.5 vCPU and 512 MB each, priced from the seeded AWS us-east-1 catalog:

| Line | Formula | Result |
| --- | --- | --- |
| CPU | 0.5 vCPU × $0.04048 × 730 h | $14.78 |
| Memory | 0.5 GB × $0.004445 × 730 h | $1.62 |
| Storage | 1 GB × $0.08 | $0.08 |
| Per environment | | $16.48 (project $32.96 / month) |

The page labels these as modeled estimates, not provider bills. No recommendation was produced: the
rules need at least 24 hours of usage samples, and the environments were 15 minutes old. The known
dataset in `CostCalculationTest` (2 replicas × 1 vCPU, 2 GB, 10 GB storage) gives exactly
$72.8802 per month.

## 3. System load test

`infrastructure/load-tests/platform.js`: each virtual user loads a project dashboard (project,
environment metrics, deployment history: three authenticated API calls) once per second, for
60 seconds. All virtual users share one account.

With the per-user rate limit **on** (the default, 600 API requests per minute per user), most
requests above 10 users receive `429 Too Many Requests`, as designed. To measure capacity the
limit was switched off for the run (`CLOUDFLOW_RATE_LIMIT_ENABLED=false`) and restored afterwards:

| Virtual users | Requests/s | Average | P95 | Max | Errors | Backend CPU (peak) | Backend memory (peak) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 10 | 29.1 | 26.5 ms | 40.9 ms | 199.5 ms | 0 % | 45 % | 480 MiB |
| 50 | 147.0 | 16.9 ms | 42.0 ms | 139.7 ms | 0 % | 43 % | 513 MiB |
| 100 | 294.2 | 15.5 ms | 46.9 ms | 166.8 ms | 0 % | 30 % | 535 MiB |

CPU is a percentage of one core, sampled every 5 seconds with `docker stats`. These are results for
a single backend instance on a laptop, not a production cluster.

Repeat with:

```bash
k6 run -e TOKEN=<access token> -e PROJECT=<project id> -e ENV=<environment id> \
  -e VUS=50 infrastructure/load-tests/platform.js
```
