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
    assert not verify_session(token, now=1000 + 8 * 60 * 60)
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
    # Auth succeeds; the configured test process may not have a provider key.
    assert response.status_code == 503
