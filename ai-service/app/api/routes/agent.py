"""DevOps agent planning (called by the backend, which authorizes and executes)."""

from typing import Annotated

from fastapi import APIRouter, Depends

from app.api.deps import get_agent_planner
from app.core.security import require_internal_token
from app.schemas.agent import AgentPlan, AgentPlanRequest
from app.services.agent import AgentPlanner

router = APIRouter(prefix="/v1", tags=["agent"], dependencies=[Depends(require_internal_token)])


@router.post("/agent/plan", response_model=AgentPlan, response_model_by_alias=True)
def plan(
    request: AgentPlanRequest, planner: Annotated[AgentPlanner, Depends(get_agent_planner)]
) -> AgentPlan:
    return planner.plan(request)
