import os

from fastapi.testclient import TestClient

from friday import main
from friday.auth import create_session, verify_session


def configure_auth(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "adil")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "a-long-test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")


def test_signed_session_is_valid_and_expires(monkeypatch):
    configure_auth(monkeypatch)
    token = create_session("adil", now=1000)
    assert verify_session(token, now=1001)
    assert not verify_session(token, now=1000 + 365 * 24 * 60 * 60)
    assert not verify_session(token + "x", now=1001)


def test_login_requires_configured_credentials(monkeypatch):
    monkeypatch.delenv("FRIDAY_LOGIN_USERNAME", raising=False)
    monkeypatch.delenv("FRIDAY_LOGIN_PASSWORD", raising=False)
    monkeypatch.delenv("FRIDAY_AUTH_SECRET", raising=False)
    client = TestClient(main.app)
    response = client.post("/auth/login", json={"username": "adil", "password": "anything"})
    assert response.status_code == 503


def test_login_and_protected_route(monkeypatch):
    configure_auth(monkeypatch)
    monkeypatch.setattr(main, "LLM_API_KEY", "")
    client = TestClient(main.app)
    login = client.post("/auth/login", json={
        "username": "adil", "password": "a-long-test-password"
    })
    assert login.status_code == 200
    token = login.json()["access_token"]
    assert client.post("/orchestrate", json={"message": "hello"}).status_code == 401
    response = client.post(
        "/orchestrate", json={"message": "hello"},
        headers={"Authorization": "Bearer " + token}
    )
    # The orchestrator reports a structured failure when the provider key is absent.
    assert response.status_code == 200
    assert response.json()["status"] == "failed"
    assert response.json()["stages"][0]["status"] == "failed"


def test_wrong_password_is_rejected_without_session(monkeypatch):
    configure_auth(monkeypatch)
    client = TestClient(main.app)
    response = client.post("/auth/login", json={
        "username": "adil", "password": "wrong-password"
    })
    assert response.status_code == 401
    assert "access_token" not in response.json()


def test_trader_series_route_requires_authentication_and_is_rate_limited(monkeypatch):
    configure_auth(monkeypatch)
    monkeypatch.setattr(main, "LLM_API_KEY", "")
    client = TestClient(main.app)

    unauthenticated = client.post("/trading/series-script", json={})
    assert unauthenticated.status_code == 401

    headers = {"Authorization": "Bearer " + create_session("adil")}
    configured_request = client.post("/trading/series-script", json={}, headers=headers)
    assert configured_request.status_code == 503
    assert "/trading/series-script" in main._AUTH_PATHS
    assert "/trading/series-script" in main._RATE_LIMIT_PATHS


def test_video_submission_and_polling_routes_are_rate_limited():
    protected_video_routes = {
        "/trading/video/create", "/trading/video/status",
        "/trading/video/cogvideox/create", "/trading/video/cogvideox/status",
        "/trading/video/kie/create", "/trading/video/kie/status",
    }
    assert protected_video_routes <= main._RATE_LIMIT_PATHS


def test_video_provider_links_must_be_safe_https_urls():
    assert main._safe_provider_video_url("https://cdn.example.org/video.mp4") == "https://cdn.example.org/video.mp4"
    assert main._safe_provider_video_url("http://cdn.example.org/video.mp4") is None
    assert main._safe_provider_video_url("javascript:alert(1)") is None
    assert main._safe_provider_video_url("https://user:pass@example.org/video.mp4") is None
    assert main._safe_provider_video_url(None) is None


def test_login_attempts_are_rate_limited(monkeypatch):
    configure_auth(monkeypatch)
    main._request_times.clear()
    client = TestClient(main.app)
    responses = [
        client.post("/auth/login", json={
            "username": "adil", "password": "wrong-password"
        })
        for _ in range(main._RATE_LIMIT_MAX_REQUESTS + 1)
    ]
    assert all(response.status_code == 401 for response in responses[:-1])
    assert responses[-1].status_code == 429
    assert responses[-1].headers["retry-after"] == "60"
    main._request_times.clear()
