from fastapi.testclient import TestClient

from friday import main
from friday.orchestration import build_task_plan
from friday.auth import create_session


def auth_headers(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "test-user")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    return {"Authorization": "Bearer " + create_session("test-user")}


def test_planner_registers_quality_reviewer():
    assert main.AGENTS["quality"].name == "Quality & Verification"


def test_planner_routes_instagram_reels_to_instagram_specialist():
    assert main.AGENTS["social"].name == "Instagram Studio"
    assert main.choose_agent("Create Instagram Reels captions and hooks") == "social"


def test_planner_routes_school_to_trader_anime_series_before_youtube():
    assert build_task_plan(
        "Create a YouTube school-life to trader lifestyle anime series"
    ) == ["trader_series", "quality"]


def test_planner_builds_research_then_instagram_then_quality():
    assert build_task_plan(
        "Research latest sources and create an Instagram Reels script"
    ) == ["research", "social", "quality"]


def test_planner_builds_research_then_youtube_then_quality():
    assert build_task_plan("Research latest sources and create a YouTube Shorts script") == ["research", "youtube", "quality"]


def test_planner_builds_code_then_security_then_quality():
    assert build_task_plan("Debug this Python API and review security") == ["coding", "security", "quality"]


def test_planner_limits_simple_requests_to_one_specialist():
    assert build_task_plan("Hello Friday") == ["general"]


def test_orchestrator_hands_outputs_through_quality_review(monkeypatch):
    headers = auth_headers(monkeypatch)
    calls = []

    async def fake_chat(request):
        calls.append(request)
        return main.ChatResponse(
            reply=f"Output from {request.agent}",
            agent=request.agent,
            agent_name=request.agent.title(),
            model="test-free-model",
        )

    monkeypatch.setattr(main, "chat", fake_chat)
    client = TestClient(main.app)
    response = client.post("/orchestrate", json={
        "message": "Research latest sources and create a YouTube Shorts script"
    }, headers=headers)

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "completed"
    assert body["plan"] == ["research", "youtube", "quality"]
    assert body["completed_stages"] == 3
    assert len(calls) == 3
    assert "Output from research" in calls[1].message
    assert "Output from youtube" in calls[2].message
    assert "quality" in calls[2].message.lower()
    assert body["final_output"] == "Output from quality"


def test_orchestrator_stops_after_failed_stage(monkeypatch):
    headers = auth_headers(monkeypatch)
    calls = []

    async def fake_chat(request):
        calls.append(request)
        if request.agent == "youtube":
            from fastapi import HTTPException
            raise HTTPException(status_code=502, detail="Free model quota unavailable")
        return main.ChatResponse(
            reply="Research done", agent="research",
            agent_name="Research Analyst", model="test-free-model"
        )

    monkeypatch.setattr(main, "chat", fake_chat)
    client = TestClient(main.app)
    response = client.post("/orchestrate", json={
        "message": "Research latest sources and create a YouTube Shorts script"
    }, headers=headers)

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "partial"
    assert body["completed_stages"] == 1
    assert body["stages"][-1]["status"] == "failed"
    assert len(calls) == 2
    assert "no paid-model fallback" in body["message"]


def test_system_diagnostics_requires_a_signed_session(monkeypatch):
    auth_headers(monkeypatch)
    client = TestClient(main.app)

    response = client.get("/system/diagnostics")

    assert response.status_code == 401


def test_system_diagnostics_reports_agent_and_provider_flags_without_secrets(monkeypatch):
    headers = auth_headers(monkeypatch)
    monkeypatch.setattr(main, "LLM_API_KEY", "private-llm-key")
    monkeypatch.setenv("AGNES_API_KEY", "private-agnes-key")
    monkeypatch.setenv("KIE_API_KEY", "private-kie-key")
    monkeypatch.setattr(main, "TAVILY_API_KEY", "private-tavily-key")
    monkeypatch.delenv("FRIDAY_GITHUB_TOKEN", raising=False)
    monkeypatch.delenv("ZHIPU_API_KEY", raising=False)
    monkeypatch.delenv("BIGMODEL_API_KEY", raising=False)

    response = TestClient(main.app).get("/system/diagnostics", headers=headers)

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["agent_count"] == len(main.AGENTS)
    assert {agent["id"] for agent in body["agents"]} == set(main.AGENTS)
    providers = {provider["id"]: provider for provider in body["providers"]}
    assert providers["agnes"]["configured"] is True
    assert providers["grok_imagine"]["configured"] is True
    assert providers["cogvideox"]["configured"] is False
    assert providers["tavily"]["configured"] is True
    assert providers["github_cpu_renderer"]["configured"] is False
    assert "private-llm-key" not in response.text
    assert "private-agnes-key" not in response.text
    assert "private-kie-key" not in response.text
    assert "private-tavily-key" not in response.text


def test_creator_job_polling_has_separate_higher_read_limit(monkeypatch):
    headers = auth_headers(monkeypatch)
    main._request_times.clear()
    client = TestClient(main.app)

    # A status-polling cadence of one request every few seconds must not
    # consume the write quota for create/approve/cancel operations.
    reads = [
        client.get("/creator/jobs", headers=headers)
        for _ in range(main._CREATOR_READ_RATE_LIMIT_MAX_REQUESTS)
    ]
    assert all(response.status_code != 429 for response in reads)
    assert reads[-1].status_code != 429

    writes = [
        client.post("/creator/jobs", headers=headers, json={"topic": "A creator job"})
        for _ in range(main._RATE_LIMIT_MAX_REQUESTS + 1)
    ]
    assert all(response.status_code in (202, 503) for response in writes[:-1])
    assert writes[-1].status_code == 429
    main._request_times.clear()


def test_expensive_api_routes_have_a_per_process_request_limit(monkeypatch):
    headers = auth_headers(monkeypatch)
    monkeypatch.setattr(main, "LLM_API_KEY", "")
    main._request_times.clear()
    client = TestClient(main.app)
    responses = [
        client.post("/chat", json={"message": "hello"},
                    headers=headers)
        for _ in range(main._RATE_LIMIT_MAX_REQUESTS + 1)
    ]
    assert all(response.status_code == 503 for response in responses[:-1])
    assert responses[-1].status_code == 429
    assert responses[-1].headers["retry-after"] == "60"
    main._request_times.clear()
