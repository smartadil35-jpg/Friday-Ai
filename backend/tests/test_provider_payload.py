from fastapi.testclient import TestClient

from friday import main
from friday.auth import create_session


def auth_headers(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "test-user")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "test-password-long-enough")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    return {"Authorization": "Bearer " + create_session("test-user")}


class FakeResponse:
    def raise_for_status(self):
        return None

    def json(self):
        return {
            "model": "test-model",
            "choices": [{"message": {"content": "FRIDAY test reply"}}],
        }


class FakeAsyncClient:
    def __init__(self, captured, *args, **kwargs):
        self.captured = captured

    async def __aenter__(self):
        return self

    async def __aexit__(self, exc_type, exc, traceback):
        return False

    async def post(self, url, *, json, headers):
        self.captured.append({"url": url, "json": json, "headers": headers})
        return FakeResponse()


def run_chat_with_stub(monkeypatch, base_url, model, agent="general"):
    captured = []
    monkeypatch.setattr(main, "LLM_API_KEY", "test-provider-key")
    monkeypatch.setattr(main, "LLM_BASE_URL", base_url)
    monkeypatch.setattr(main, "LLM_MODEL", model)

    class StubClient(FakeAsyncClient):
        def __init__(self, *args, **kwargs):
            super().__init__(captured, *args, **kwargs)

    monkeypatch.setattr(main.httpx, "AsyncClient", StubClient)
    main._request_times.clear()
    response = TestClient(main.app).post(
        "/chat",
        json={"message": "Hello Friday", "agent": agent},
        headers=auth_headers(monkeypatch),
    )
    assert response.status_code == 200, response.text
    assert response.json()["reply"] == "FRIDAY test reply"
    assert len(captured) == 1
    return captured[0]["json"]


def test_openai_gpt62_payload_uses_supported_completion_limit_without_temperature(monkeypatch):
    payload = run_chat_with_stub(
        monkeypatch,
        "https://api.openai.com/v1",
        "gpt-6.2-astra",
    )

    assert payload["model"] == "gpt-6.2-astra"
    assert payload["max_completion_tokens"] == 1200
    assert "max_tokens" not in payload
    assert "temperature" not in payload
    assert "top_p" not in payload


def test_openrouter_free_payload_keeps_compatible_max_tokens(monkeypatch):
    payload = run_chat_with_stub(
        monkeypatch,
        "https://openrouter.ai/api/v1",
        "openrouter/free",
    )

    assert payload["model"] == "google/gemma-4-31b-it:free"
    assert payload["max_tokens"] == 1200
    assert "max_completion_tokens" not in payload
    assert "temperature" not in payload


def test_friday_persona_addresses_owner_as_boss_and_matches_language(monkeypatch):
    payload = run_chat_with_stub(
        monkeypatch,
        "https://openrouter.ai/api/v1",
        "openrouter/free",
    )

    system_prompt = payload["messages"][0]["content"]
    assert "Address the user as Boss naturally" in system_prompt
    assert "Prefer Roman-script Hinglish when the user types Roman Hindi" in system_prompt
    assert "Do not use shayari" in system_prompt
    assert "FRIDAY has a feminine persona" in system_prompt
    assert "main karti hoon" in system_prompt
    assert "Never use masculine self-reference" in system_prompt



def test_youtube_creator_agent_has_larger_json_completion_budget(monkeypatch):
    payload = run_chat_with_stub(
        monkeypatch,
        "https://openrouter.ai/api/v1",
        "openrouter/free",
        agent="youtube",
    )
    assert payload["max_tokens"] == 4000
    assert "max_completion_tokens" not in payload
