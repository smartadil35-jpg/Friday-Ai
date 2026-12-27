from fastapi.testclient import TestClient

from friday import main
from friday.auth import create_session


def auth_headers(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "test-user")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "test-password-long-enough")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    return {"Authorization": "Bearer " + create_session("test-user")}


def test_earning_plan_requires_authentication(monkeypatch):
    auth_headers(monkeypatch)
    response = TestClient(main.app).post("/earning/plan", json={})
    assert response.status_code == 401


def test_earning_plan_is_zero_budget_and_discloses_planning_only(monkeypatch):
    headers = auth_headers(monkeypatch)
    calls = []

    async def fake_chat(request):
        calls.append(request)
        return main.ChatResponse(
            reply="Freelancing ko pehle test karo. Portfolio sample banao.",
            agent="research",
            agent_name="Research Analyst",
            model="test-free-model",
        )

    monkeypatch.setattr(main, "chat", fake_chat)
    main._request_times.clear()
    response = TestClient(main.app).post(
        "/earning/plan",
        headers=headers,
        json={
            "goal": "Find the best realistic zero-budget earning opportunity",
            "skills": "Beginner; phone and laptop",
            "available_hours_per_day": 2,
            "channels": ["freelancing", "youtube", "instagram", "trading"],
        },
    )

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["status"] == "plan_created"
    assert body["budget"] == "INR 0"
    assert body["execution"] == "planning_only"
    assert body["live_research_performed"] is False
    assert body["approval_required_for_external_actions"] is True
    assert body["channels_compared"] == ["freelancing", "youtube", "instagram", "trading"]
    assert len(calls) == 1
    assert "ZERO-BUDGET" in calls[0].message
    assert "paper trading only" in calls[0].message.lower()
    main._request_times.clear()


def test_earning_plan_rejects_unknown_channel(monkeypatch):
    headers = auth_headers(monkeypatch)
    response = TestClient(main.app).post(
        "/earning/plan",
        headers=headers,
        json={"channels": ["crypto_signals"]},
    )
    assert response.status_code == 400


def test_earning_workspace_requires_authentication(monkeypatch):
    auth_headers(monkeypatch)
    response = TestClient(main.app).post(
        "/earning/workspace",
        json={"channel": "freelancing", "task": "Prepare a beginner service offer"},
    )
    assert response.status_code == 401


def test_earning_workspace_prepares_freelance_draft_without_external_action(monkeypatch):
    headers = auth_headers(monkeypatch)
    calls = []

    async def fake_chat(request):
        calls.append(request)
        return main.ChatResponse(
            reply="Service offer aur proposal draft tayyar.",
            agent="research", agent_name="Research Analyst", model="test-model",
        )

    monkeypatch.setattr(main, "chat", fake_chat)
    main._request_times.clear()
    response = TestClient(main.app).post(
        "/earning/workspace",
        headers=headers,
        json={"channel": "freelancing", "task": "Prepare a data-entry service offer"},
    )
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["status"] == "work_product_prepared"
    assert body["execution"] == "draft_only"
    assert body["external_actions_performed"] is False
    assert body["budget"] == "INR 0"
    assert "Never invent a client" in calls[0].message
    main._request_times.clear()


def test_earning_workspace_rejects_unknown_channel(monkeypatch):
    headers = auth_headers(monkeypatch)
    response = TestClient(main.app).post(
        "/earning/workspace",
        headers=headers,
        json={"channel": "crypto", "task": "Make money"},
    )
    assert response.status_code == 422

# Regression coverage: zero-budget earning tools must remain draft-only and authenticated.


def test_ecommerce_research_requires_authentication(monkeypatch):
    auth_headers(monkeypatch)
    response = TestClient(main.app).post(
        "/earning/ecommerce/research",
        json={"niche": "home organization"},
    )
    assert response.status_code == 401


def test_ecommerce_research_is_zero_spend_and_draft_only(monkeypatch):
    headers = auth_headers(monkeypatch)
    calls = []

    async def fake_chat(request):
        calls.append(request)
        return main.ChatResponse(
            reply="Pehle customer demand validate karo; abhi inventory mat kharido.",
            agent="earning", agent_name="Earning Operator", model="test-model",
        )

    monkeypatch.setattr(main, "chat", fake_chat)
    main._request_times.clear()
    response = TestClient(main.app).post(
        "/earning/ecommerce/research",
        headers=headers,
        json={"niche": "home organization", "budget_inr": 0},
    )
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["status"] == "validation_pack_prepared"
    assert body["execution"] == "research_and_draft_only"
    assert body["external_actions_performed"] is False
    assert body["budget_inr"] == 0
    assert body["live_research_performed"] is False
    assert "ZERO-SPEND validation" in calls[0].message
    assert "unit-economics worksheet" in calls[0].message
    main._request_times.clear()


def test_ecommerce_research_rejects_negative_budget(monkeypatch):
    headers = auth_headers(monkeypatch)
    response = TestClient(main.app).post(
        "/earning/ecommerce/research",
        headers=headers,
        json={"niche": "home organization", "budget_inr": -1},
    )
    assert response.status_code == 422
