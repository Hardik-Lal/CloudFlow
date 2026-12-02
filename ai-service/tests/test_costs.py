from fastapi.testclient import TestClient

from app.schemas.costs import CostExplainRequest, ExplanationMode
from app.services.costs import CostExplainer
from app.services.llm import LlmUnavailableError
from tests.conftest import RecordingLlm

REQUEST = CostExplainRequest(
    recommendationType="CPU_RIGHTSIZE",
    title="Lower the CPU limit of Staging",
    evidence={"observedHours": 48.0, "cpuP95PercentOfCore": 3.1, "allocatedVcpu": 1},
    savingsLow=20.69,
    savingsHigh=26.6,
    currency="USD",
)


def test_rules_explanation_without_model() -> None:
    result = CostExplainer(RecordingLlm(), llm_configured=False).explain(REQUEST)
    assert result.mode == ExplanationMode.RULES
    assert "20.69 to 26.60 USD" in result.explanation
    assert "48.0 hours" in result.explanation
    assert "modeled estimate" in result.explanation


def test_model_explanation_is_used_when_it_only_uses_given_numbers() -> None:
    llm = RecordingLlm()
    llm.response = {
        "explanation": "P95 CPU was 3.1% over 48 hours, so about 20.69 to 26.6 USD a month could"
        " be saved (an estimate)."
    }
    result = CostExplainer(llm, llm_configured=True).explain(REQUEST)
    assert result.mode == ExplanationMode.LLM


def test_model_explanation_with_invented_numbers_is_rejected() -> None:
    llm = RecordingLlm()
    llm.response = {"explanation": "You will save exactly 999 USD every month."}
    result = CostExplainer(llm, llm_configured=True).explain(REQUEST)
    assert result.mode == ExplanationMode.RULES


def test_model_outage_falls_back_to_rules() -> None:
    class Down(RecordingLlm):
        def complete_json(self, *args, **kwargs):  # type: ignore[no-untyped-def]
            raise LlmUnavailableError("down")

    assert CostExplainer(Down(), llm_configured=True).explain(REQUEST).mode == ExplanationMode.RULES


def test_explain_endpoint(client: TestClient) -> None:
    response = client.post("/v1/costs/explain", json=REQUEST.model_dump(by_alias=True))
    assert response.status_code == 200
    assert response.json()["mode"] in {"LLM", "RULES"}
    unauthorized = client.post(
        "/v1/costs/explain",
        json=REQUEST.model_dump(by_alias=True),
        headers={"X-Internal-Token": "wrong"},
    )
    assert unauthorized.status_code == 401
