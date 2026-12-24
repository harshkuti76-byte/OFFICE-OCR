"""Phase 2 interface: local offline LLM integration (Ollama + Qwen2.5 7B)."""

from typing import Protocol


class LocalAIClient(Protocol):
    def complete(self, prompt: str) -> str: ...

