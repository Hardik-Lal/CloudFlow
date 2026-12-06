"""The language-model boundary: embeddings and structured (JSON schema) completions."""

import json
import logging
import re
from typing import Any, Protocol

from openai import APIError, OpenAI

from app.core.config import Settings
from app.services.prompts import OUTPUT_RULES

log = logging.getLogger(__name__)


#: Fields with prose shown to people. Quoted evidence and generated file content are left untouched.
_PROSE_KEYS = frozenset({"answer", "likelyCause", "recommendedActions", "explanation", "summary"})
_FOREIGN_SCRIPT = re.compile(r"[\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af]")
_REMINDER = "\n\nReply in English only, as plain text without Markdown."
_ATTEMPTS = 2


def _prose(result: dict[str, Any]) -> list[str]:
    texts: list[str] = []
    for key in _PROSE_KEYS & result.keys():
        value = result[key]
        texts.extend(
            v for v in (value if isinstance(value, list) else [value]) if isinstance(v, str)
        )
    return texts


def _plain(text: str) -> str:
    """Remove Markdown markers that small models add despite instructions."""
    text = re.sub(r"^[ \t]{0,3}#{1,6}[ \t]*", "", text, flags=re.MULTILINE)
    return text.replace("**", "").replace("__", "").replace("`", "")


def _clean(result: dict[str, Any]) -> dict[str, Any]:
    for key in _PROSE_KEYS & result.keys():
        value = result[key]
        if isinstance(value, str):
            result[key] = _plain(value)
        elif isinstance(value, list):
            result[key] = [_plain(v) if isinstance(v, str) else v for v in value]
    return result


class LlmUnavailableError(RuntimeError):
    """The model provider is not configured or failed; callers answer 503."""


class LlmClient(Protocol):
    def embed(self, texts: list[str]) -> list[list[float]]: ...

    def complete_json(
        self, system: str, user: str, schema_name: str, schema: dict[str, Any]
    ) -> dict[str, Any]: ...


class OpenAiLlmClient:
    """OpenAI implementation using Chat Completions with strict JSON-schema output."""

    _EMBED_BATCH = 64

    def __init__(self, settings: Settings) -> None:
        self._settings = settings
        self._client = (
            OpenAI(api_key=settings.openai_api_key, base_url=settings.openai_base_url)
            if settings.ai_configured
            else None
        )

    def embed(self, texts: list[str]) -> list[list[float]]:
        client = self._require_client()
        vectors: list[list[float]] = []
        try:
            for start in range(0, len(texts), self._EMBED_BATCH):
                extra = (
                    {"dimensions": self._settings.embedding_dimensions}
                    if self._settings.embedding_send_dimensions
                    else {}
                )
                response = client.embeddings.create(
                    model=self._settings.embedding_model,
                    input=texts[start : start + self._EMBED_BATCH],
                    **extra,
                )
                vectors.extend(self._fit(item.embedding) for item in response.data)
        except APIError as e:
            raise LlmUnavailableError(f"Embedding request failed: {e.message}") from e
        return vectors

    def _fit(self, vector: list[float]) -> list[float]:
        """Zero-pad a smaller vector to the column size; padding does not change cosine distance."""
        size = self._settings.embedding_dimensions
        if len(vector) > size:
            raise LlmUnavailableError(
                f"The embedding model returns {len(vector)} dimensions; the store holds {size}"
            )
        return list(vector) + [0.0] * (size - len(vector))

    def complete_json(
        self, system: str, user: str, schema_name: str, schema: dict[str, Any]
    ) -> dict[str, Any]:
        client = self._require_client()
        for attempt in range(1, _ATTEMPTS + 1):
            result = self._complete_once(client, system, user + _REMINDER, schema_name, schema)
            if not any(_FOREIGN_SCRIPT.search(text) for text in _prose(result)):
                return _clean(result)
            log.warning("Model answered in another language (attempt %d of %d)", attempt, _ATTEMPTS)
        raise LlmUnavailableError("The model did not answer in English; try again")

    def _complete_once(
        self, client: OpenAI, system: str, user: str, schema_name: str, schema: dict[str, Any]
    ) -> dict[str, Any]:
        try:
            response = client.chat.completions.create(
                model=self._settings.chat_model,
                messages=[
                    {"role": "system", "content": f"{system.rstrip()}\n\n{OUTPUT_RULES}"},
                    {"role": "user", "content": user},
                ],
                response_format={
                    "type": "json_schema",
                    "json_schema": {"name": schema_name, "schema": schema, "strict": True},
                },
            )
        except APIError as e:
            raise LlmUnavailableError(f"Completion request failed: {e.message}") from e
        content = response.choices[0].message.content
        if not content:
            raise LlmUnavailableError("The model returned an empty response")
        return json.loads(content)

    def _require_client(self) -> OpenAI:
        if self._client is None:
            raise LlmUnavailableError(
                "AI is not configured: set AI_SERVICE_OPENAI_API_KEY for the AI service"
            )
        return self._client
