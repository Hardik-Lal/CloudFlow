"""Models for the DevOps agent planner: a message in, one allowlisted tool proposal out."""

from enum import StrEnum

from pydantic import BaseModel, ConfigDict, Field


class AgentTool(StrEnum):
    """The only operations the agent may propose. The backend owns execution and authorization."""

    GET_PROJECT_STATUS = "get_project_status"
    GET_RESOURCE_METRICS = "get_resource_metrics"
    GET_DEPLOYMENT_LOGS = "get_deployment_logs"
    EXPLAIN_DEPLOYMENT_FAILURE = "explain_deployment_failure"
    DEPLOY_PROJECT = "deploy_project"
    RESTART_SERVICE = "restart_service"
    ROLLBACK_DEPLOYMENT = "rollback_deployment"
    SCALE_SERVICE = "scale_service"


class EnvironmentName(StrEnum):
    DEVELOPMENT = "DEVELOPMENT"
    STAGING = "STAGING"
    PRODUCTION = "PRODUCTION"


class PlannerMode(StrEnum):
    #: The language model chose the tool.
    LLM = "LLM"
    #: Deterministic keyword rules chose the tool (no model configured, or the model failed).
    RULES = "RULES"


class AgentEnvironment(BaseModel):
    type: EnvironmentName
    branch: str | None = None


class AgentPlanRequest(BaseModel):
    message: str = Field(min_length=1, max_length=1000)
    #: The project's environments, so the model can name one. No secrets, no ids.
    environments: list[AgentEnvironment] = Field(default_factory=list)


class ToolArguments(BaseModel):
    """Strict arguments: unknown fields are rejected, and the backend validates them again."""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    environment: EnvironmentName | None = None
    commit_sha: str | None = Field(
        default=None, pattern=r"^[0-9a-f]{7,40}$", serialization_alias="commitSha"
    )
    min_replicas: int | None = Field(default=None, ge=1, le=10, serialization_alias="minReplicas")
    max_replicas: int | None = Field(default=None, ge=1, le=10, serialization_alias="maxReplicas")


class AgentPlan(BaseModel):
    """A proposal only: nothing has happened when the backend receives it."""

    reply: str
    tool: AgentTool | None
    arguments: ToolArguments
    mode: PlannerMode
