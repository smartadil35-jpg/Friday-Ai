from fastapi.testclient import TestClient

from friday import main
from friday.auth import create_session


def configure_auth(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "adil")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "a-long-test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")


def test_github_video_dispatch_requires_friday_login(monkeypatch):
    configure_auth(monkeypatch)
    monkeypatch.setenv("FRIDAY_GITHUB_TOKEN", "fake-token")
    client = TestClient(main.app)
    response = client.post("/github/video-jobs", json={"market": "gold"})
    assert response.status_code == 401


def test_github_video_dispatch_requires_server_token(monkeypatch):
    configure_auth(monkeypatch)
    monkeypatch.delenv("FRIDAY_GITHUB_TOKEN", raising=False)
    token = create_session("adil")
    client = TestClient(main.app)
    response = client.post(
        "/github/video-jobs", json={"market": "gold"},
        headers={"Authorization": "Bearer " + token},
    )
    assert response.status_code == 503
    assert "FRIDAY_GITHUB_TOKEN" in response.json()["detail"]


def test_github_video_job_validates_inputs(monkeypatch):
    configure_auth(monkeypatch)
    monkeypatch.setenv("FRIDAY_GITHUB_TOKEN", "fake-token")
    token = create_session("adil")
    client = TestClient(main.app)
    response = client.post(
        "/github/video-jobs",
        json={"market": "bitcoin", "duration": 90},
        headers={"Authorization": "Bearer " + token},
    )
    assert response.status_code == 422


def test_github_video_routes_are_rate_limited_and_authenticated():
    assert {"/github/video-jobs", "/github/video-jobs/latest"} <= main._RATE_LIMIT_PATHS
    assert {"/github/video-jobs", "/github/video-jobs/latest"} <= main._AUTH_PATHS
