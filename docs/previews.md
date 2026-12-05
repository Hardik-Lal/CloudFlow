# Pull-request preview environments (CloudFlow 2.0, feature 2)

Every open pull request gets its own temporary copy of the application, built from the PR's exact
head commit, with its own URL. Reviewers click a link instead of checking out the branch.

## Flow

```mermaid
sequenceDiagram
    participant GH as GitHub
    participant BE as Spring Boot (GithubWebhookService → PreviewService)
    participant Run as PreviewRunner (2 worker threads)
    participant RT as Docker / Kubernetes
    participant Edge as Edge router (Traefik)

    GH->>BE: pull_request opened / synchronize (HMAC-signed, X-GitHub-Delivery)
    BE->>BE: verify signature, ignore a repeated delivery id
    BE->>BE: upsert preview (one per project + PR), limit 5 active per project
    BE->>Run: job after commit
    Run->>GH: download the tarball of the exact head SHA
    Run->>RT: build image :pr-<n>-<sha7>, scan, push, run (isolated network / namespace)
    Run->>Run: health check, then retire the previous preview container
    Edge->>BE: poll routes every 2 s → pr-<n>-<project>.localhost:8088
    GH->>BE: pull_request closed
    BE->>Run: cleanup: workload, namespace, volume, image tag
```

## Rules

| Rule | How |
| --- | --- |
| Exact commit | The job carries the PR head SHA from the webhook; the image tag contains it. A newer push while building queues one more build; an outdated build is never marked ready. |
| Idempotent | `(project_id, pull_request_number)` is unique; GitHub's `X-GitHub-Delivery` is stored in `github_webhook_deliveries` and repeats are ignored. |
| No production secrets | Only **non-secret** variables of the Development environment (Staging if there is none) are passed in. Production is never used. |
| Isolation (Docker) | Network `cloudflow-previews`, separate from the environments' network; CPU/memory caps. |
| Isolation (Kubernetes) | Namespace `cf-pr-<n>-<project>` with ResourceQuota, LimitRange, a NetworkPolicy (no access to other namespaces or the cluster CIDRs), and a ServiceAccount without a token. |
| Cleanup | On PR close, manual removal, or 48 h (`CLOUDFLOW_PREVIEW_TTL`) without activity. A janitor every 5 min retries failed cleanups and removes orphans left after a crash. |
| Audit | `PREVIEW_CREATED`, `_UPDATED`, `_READY`, `_FAILED`, `_CLEANED_UP`. |

## Setting up the webhook (local demo)

1. `brew install cloudflared`, then `cloudflared tunnel --url http://localhost:8081` — it prints a
   temporary `https://….trycloudflare.com` address.
2. Set `CLOUDFLOW_GITHUB_WEBHOOK_SECRET` in `infrastructure/.env` (`openssl rand -hex 32`) and
   restart the backend.
3. In the GitHub repository: Settings → Webhooks → Add webhook. Payload URL
   `https://….trycloudflare.com/api/v1/webhooks/github`, content type `application/json`, the same
   secret, events **Pull requests** (plus Workflow runs/jobs for CI/CD).

Quick-tunnel addresses change every time `cloudflared` starts. After step 2, one command does
steps 1 and 3 and keeps the tunnel open until Ctrl+C:

```bash
infrastructure/scripts/webhook-tunnel.sh owner/repo
```

It creates the webhook, or updates the one already pointing at `/api/v1/webhooks/github`, and
sends a ping (expect `202` under Settings → Webhooks → Recent Deliveries).

Without a webhook, previews can be created from the **Previews** tab with a PR number.

## Data model (`V13__preview_environments.sql`)

`preview_environments` (status `QUEUED → BUILDING → DEPLOYING → READY`, or `FAILED`; cleanup
`CLEANING → DELETED`) and `github_webhook_deliveries`.

## Tests

`backend/.../preview/PreviewIntegrationTest.java`: signed webhook → ready preview without secrets,
new commit rebuilds the exact SHA, redelivery ignored, close cleans up, unsigned webhooks rejected,
manual creation needs an open PR and the deploy permission, expired previews removed by the janitor.
