"""OpenAiLlmClient against OpenAI-compatible servers (e.g. Ollama), with the HTTP client faked."""

from types import SimpleNamespace
from typing import Any

import pytest

from app.core.config import Settings
from app.services.llm import LlmUnavailableError, OpenAiLlmClient


class FakeEmbeddings:
    def __init__(self, size: int) -> None:
        self.size = size
        self.calls: list[dict[str, Any]] = []

    def create(self, **kwargs: Any) -> SimpleNamespace:
        self.calls.append(kwargs)
        return SimpleNamespace(
            data=[SimpleNamespace(embedding=[1.0] * self.size) for _ in kwargs["input"]]
        )


def client_with(size: int, **settings: Any) -> tuple[OpenAiLlmClient, FakeEmbeddings]:
    client = OpenAiLlmClient(Settings(openai_api_key="key", embedding_dimensions=8, **settings))
    fake = FakeEmbeddings(size)
    client._client = SimpleNamespace(embeddings=fake)  # type: ignore[assignment]
    return client, fake


def test_openai_gets_the_dimensions_parameter() -> None:
    client, fake = client_with(8)
    assert client.embed(["a"]) == [[1.0] * 8]
    assert fake.calls[0]["dimensions"] == 8


def test_smaller_local_vectors_are_zero_padded_without_dimensions() -> None:
    client, fake = client_with(3, embedding_send_dimensions=False)
    assert client.embed(["a", "b"]) == [[1.0, 1.0, 1.0, 0, 0, 0, 0, 0]] * 2
    assert "dimensions" not in fake.calls[0]


def test_larger_vectors_are_rejected() -> None:
    client, _ = client_with(9, embedding_send_dimensions=False)
    with pytest.raises(LlmUnavailableError, match="9 dimensions"):
        client.embed(["a"])


def test_blank_base_url_means_the_default_endpoint() -> None:
    assert Settings(openai_base_url="").openai_base_url is None
    url = "http://host.docker.internal:11434/v1"
    assert Settings(openai_base_url=url).openai_base_url == url
