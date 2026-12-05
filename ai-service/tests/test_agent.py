from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.schemas.agent import AgentPlanRequest, AgentTool, EnvironmentName, PlannerMode
from app.services.agent import AgentPlanner, rule_based_tool
from app.services.llm import LlmUnavailableError
from tests.conftest import RecordingLlm


@pytest.mark.parametrize(
    ("message", "tool"),
    [
        ("Show the status of staging", AgentTool.GET_PROJECT_STATUS),
        ("Show unhealthy projects", AgentTool.GET_PROJECT_STATUS),
        ("Show the latest deployment", None),
        ("Explain the latest deployment failure", AgentTool.EXPLAIN_DEPLOYMENT_FAILURE),
        ("Why did my deploy fail?", AgentTool.EXPLAIN_DEPLOYMENT_FAILURE),
        ("Show me the deployment logs", AgentTool.GET_DEPLOYMENT_LOGS),
        ("What is the CPU and memory usage?", AgentTool.GET_RESOURCE_METRICS),
        ("Deploy the latest commit to staging", AgentTool.DEPLOY_PROJECT),
        ("Please redeploy dev", AgentTool.DEPLOY_PROJECT),
        ("Restart production", AgentTool.RESTART_SERVICE),
        ("Roll back production", AgentTool.ROLLBACK_DEPLOYMENT),
        ("Revert the last release", AgentTool.ROLLBACK_DEPLOYMENT),
        ("Tell me a joke", None),
    ],
)
def test_rules_choose_the_expected_tool(message: str, tool: AgentTool | None) -> None:
    assert rule_based_tool(message.lower()) == tool


def test_rules_extract_environment_and_commit() -> None:
    plan = AgentPlanner(RecordingLlm(), llm_configured=False).plan(
        AgentPlanRequest(message="Deploy commit abc1234 to Production")
    )
    assert plan.mode == PlannerMode.RULES
    assert plan.tool == AgentTool.DEPLOY_PROJECT
    assert plan.arguments.environment == EnvironmentName.PRODUCTION
    assert plan.arguments.commit_sha == "abc1234"


def test_unknown_requests_get_help_and_no_tool() -> None:
    plan = AgentPlanner(RecordingLlm(), llm_configured=False).plan(
        AgentPlanRequest(message="What's the weather?")
    )
    assert plan.tool is None
    assert "I can check status" in plan.reply


def test_model_choice_is_used_when_configured() -> None:
    llm = RecordingLlm()
    llm.response = {
        "reply": "I can roll back staging; it needs your approval.",
        "tool": "rollback_deployment",
        "environment": "STAGING",
        "commit_sha": None,
    }
    plan = AgentPlanner(llm, llm_configured=True).plan(
        AgentPlanRequest(message="staging is broken, go back to the old version")
    )
    assert plan.mode == PlannerMode.LLM
    assert plan.tool == AgentTool.ROLLBACK_DEPLOYMENT
    assert plan.arguments.environment == EnvironmentName.STAGING
    assert "<<<\nstaging is broken" in llm.prompts[0]


@pytest.mark.parametrize(
    "response",
    [
        {"reply": "x", "tool": "rm_rf_everything", "environment": None, "commit_sha": None},
        {"reply": "x", "tool": "deploy_project", "environment": "MARS", "commit_sha": None},
        {"reply": "x", "tool": "deploy_project", "environment": None, "commit_sha": "; rm -rf"},
        {"unexpected": True},
    ],
)
def test_invalid_model_output_falls_back_to_rules(response: dict[str, Any]) -> None:
    llm = RecordingLlm()
    llm.response = response
    plan = AgentPlanner(llm, llm_configured=True).plan(
        AgentPlanRequest(message="Show logs for dev")
    )
    assert plan.mode == PlannerMode.RULES
    assert plan.tool == AgentTool.GET_DEPLOYMENT_LOGS


def test_model_outage_falls_back_to_rules() -> None:
    class FailingLlm(RecordingLlm):
        def complete_json(self, *args: Any, **kwargs: Any) -> dict[str, Any]:
            raise LlmUnavailableError("down")

    plan = AgentPlanner(FailingLlm(), llm_configured=True).plan(
        AgentPlanRequest(message="status of production")
    )
    assert plan.mode == PlannerMode.RULES
    assert plan.tool == AgentTool.GET_PROJECT_STATUS


def test_plan_endpoint_rejects_unknown_arguments_and_needs_the_token(client: TestClient) -> None:
    response = client.post(
        "/v1/agent/plan",
        json={"message": "deploy to staging", "environments": [{"type": "STAGING"}]},
    )
    assert response.status_code == 200
    body = response.json()
    assert body["tool"] == "deploy_project"
    assert body["arguments"] == {
        "environment": "STAGING",
        "commitSha": None,
        "minReplicas": None,
        "maxReplicas": None,
    }
    assert body["mode"] == "RULES"

    unauthorized = client.post(
        "/v1/agent/plan", json={"message": "hi"}, headers={"X-Internal-Token": "wrong"}
    )
    assert unauthorized.status_code == 401


@pytest.mark.parametrize(
    ("message", "low", "high"),
    [
        ("Scale staging between 2 and 5 replicas", 2, 5),
        ("scale production to 3 replicas", 3, 3),
        ("Autoscale dev 1-4", 1, 4),
        ("scale staging to 50 replicas", None, None),
        ("scale staging", None, None),
    ],
)
def test_rules_extract_replicas(message: str, low: int | None, high: int | None) -> None:
    plan = AgentPlanner(RecordingLlm(), llm_configured=False).plan(
        AgentPlanRequest(message=message)
    )
    assert plan.tool == AgentTool.SCALE_SERVICE
    assert plan.arguments.min_replicas == low
    assert plan.arguments.max_replicas == high


def test_scale_arguments_are_sent_in_camel_case() -> None:
    plan = AgentPlanner(RecordingLlm(), llm_configured=False).plan(
        AgentPlanRequest(message="scale staging between 2 and 4 replicas")
    )
    dumped = plan.model_dump(by_alias=True)["arguments"]
    assert dumped["minReplicas"] == 2
    assert dumped["maxReplicas"] == 4
