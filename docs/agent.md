# AI DevOps Agent (CloudFlow 2.0, feature 1)

The agent lets a developer operate CloudFlow in plain language — "Show unhealthy environments",
"Explain the latest deployment failure", "Deploy the latest commit to staging", "Roll back
production" — while CloudFlow, not the AI, stays in charge of what actually happens.

## Flow

```mermaid
sequenceDiagram
    actor Dev as Developer
    participant UI as Next.js (AI Agent tab)
    participant BE as Spring Boot (AgentService)
    participant AI as FastAPI (/v1/agent/plan)
    participant Svc as Existing services (deployments, monitoring)
    participant DB as PostgreSQL

    Dev->>UI: "Deploy the latest commit to staging"
    UI->>BE: POST /agent/sessions/{id}/messages
    BE->>BE: redact secrets in the message
    BE->>AI: message + environment types (no ids, no secrets)
    AI-->>BE: { tool: deploy_project, environment: STAGING }  (a proposal only)
    BE->>BE: allowlist check, resolve STAGING inside this project, RBAC check
    alt read tool
        BE->>Svc: run as the user (same checks as the UI)
        BE->>DB: action SUCCEEDED + result
    else deploy / restart / rollback
        BE->>DB: action AWAITING_APPROVAL + approval (expires in 15 min) + audit
        Dev->>UI: Approve
        UI->>BE: POST /agent/actions/{id}/approve
        BE->>BE: approver permission re-checked; status changed atomically
        BE->>Svc: DeploymentService.trigger / rollback as the approver
        BE->>DB: action SUCCEEDED / FAILED + audit
    end
    BE-->>UI: reply + action card
```

## The eight tools

| Tool | Kind | Permission | What it does |
| --- | --- | --- | --- |
| `get_project_status` | read | `DEPLOYMENT_READ` | Status, uptime and latest deployment of each environment. |
| `get_resource_metrics` | read | `DEPLOYMENT_READ` | CPU, memory, restarts, response times of one environment. |
| `get_deployment_logs` | read | `DEPLOYMENT_READ` | Last 40 lines of the latest deployment, secrets masked. |
| `explain_deployment_failure` | read | `DEPLOYMENT_READ` | Failure reason and warning/error lines; plus the RAG analysis when a model is configured. |
| `deploy_project` | change | request `DEPLOYMENT_TRIGGER`; approve the same, or `DEPLOYMENT_TRIGGER_PRODUCTION` in Production | Deploys the branch head or a given commit. |
| `restart_service` | change | as above | Redeploys the commit that is running now. |
| `rollback_deployment` | change (high risk) | as above | Returns to the previous successful deployment. |
| `scale_service` | change | as above | Sets the environment's autoscaling replicas (1–10), keeping its CPU target. Only for the Kubernetes target; otherwise the agent explains why. |

## Safety rules (and where they are enforced)

1. **The model only chooses, never acts.** The AI service returns a tool *name* from a fixed enum
   plus typed arguments (`environment` from three values, `commitSha` matching `[0-9a-f]{7,40}`).
   Invalid output is discarded (`app/services/agent.py`), and the backend validates again
   (`AgentTool.fromWireName`, `AgentService.validCommit`). There is no shell and no manifest
   generation anywhere in the path.
2. **The model never sees ids or secrets.** It gets environment *types*; the backend maps the type
   to the environment of *this* project. An environment id from another project is ignored.
3. **Authorization is in Spring Boot.** Read tools call the existing services as the user, so the
   normal permission checks apply. Changes check the requester's permission when proposed, and the
   approver's permission (and the requester's again) immediately before running.
4. **Changes need approval.** Every deploy, restart, rollback and scale waits in `AWAITING_APPROVAL`.
   In Production the approver needs `DEPLOYMENT_TRIGGER_PRODUCTION` (Owner/Admin), so a Developer
   can ask for a production deploy but cannot run it alone. Approvals expire (15 minutes).
5. **What is approved is what runs.** A rollback stores the exact target deployment id and a
   restart the exact commit when proposed.
6. **No duplicates.** Approval moves the status with a conditional `UPDATE … WHERE status =
   'AWAITING_APPROVAL'`, so two clicks run once. A retried message (same `clientMessageId`) gets
   the stored answer, the same request again reuses the pending proposal, and `DeploymentService`
   refuses a second deployment of a busy environment.
7. **Secrets are masked** in messages (token, password and URL-credential patterns), in logs
   (environment secret values plus the same patterns), and in everything sent to the AI service.
8. **Everything is audited.** `AGENT_ACTION_PROPOSED`, `_DENIED`, `_APPROVED`, `_REJECTED`,
   `_EXPIRED`, `_EXECUTED` and `_FAILED` records carry the tool, environment, arguments and a
   correlation id that also appears on the action card ("trace …").

## Works without an OpenAI key

With `OPENAI_API_KEY` set, the language model picks the tool (`plannerMode: LLM`). Without it, or
if the model fails or returns something invalid, deterministic keyword rules pick it
(`plannerMode: RULES`). The UI shows which one chose each action. This is the "deterministic
fallback" the plan asks for, so the demo never depends on a live model.

## Data model (Flyway `V12__ai_agent.sql`)

- `agent_sessions` — one user's conversation about one project.
- `agent_messages` — user and agent messages (`content_redacted`), linked to the action they
  produced; `(session_id, client_message_id)` is unique.
- `agent_actions` — tool, environment, arguments, status, risk, planner mode, result, deployment,
  correlation id.
- `agent_action_approvals` — required permission, status, expiry, who decided and when.

## Tests

- `ai-service/tests/test_agent.py` — rule choices, model use, invalid model output and outages
  falling back to rules, endpoint authentication.
- `backend/.../agent/AgentIntegrationTest.java` — read tools, approval before deploying, double
  approval, production approver rule, viewer denied, exact rollback target, impossible actions,
  unknown tools and foreign environments, retries, expiry, secret redaction, AI outage.
- `backend/.../agent/service/AgentRedactorTest.java`, `frontend/src/lib/agent.test.ts`.
