"""Cost recommendation explanation (the backend computes every number)."""

from enum import StrEnum
from typing import Any

from pydantic import BaseModel, ConfigDict, Field


class ExplanationMode(StrEnum):
    LLM = "LLM"
    RULES = "RULES"


class CostExplainRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    recommendation_type: str = Field(alias="recommendationType", max_length=40)
    title: str = Field(max_length=300)
    evidence: dict[str, Any]
    savings_low: float = Field(alias="savingsLow", ge=0)
    savings_high: float = Field(alias="savingsHigh", ge=0)
    currency: str = Field(max_length=8)


class CostExplanation(BaseModel):
    explanation: str
    mode: ExplanationMode
