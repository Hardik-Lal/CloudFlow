"""Cost recommendation explanations (called by the backend)."""

from typing import Annotated

from fastapi import APIRouter, Depends

from app.api.deps import get_cost_explainer
from app.core.security import require_internal_token
from app.schemas.costs import CostExplainRequest, CostExplanation
from app.services.costs import CostExplainer

router = APIRouter(prefix="/v1", tags=["costs"], dependencies=[Depends(require_internal_token)])


@router.post("/costs/explain", response_model=CostExplanation)
def explain(
    request: CostExplainRequest, explainer: Annotated[CostExplainer, Depends(get_cost_explainer)]
) -> CostExplanation:
    return explainer.explain(request)
