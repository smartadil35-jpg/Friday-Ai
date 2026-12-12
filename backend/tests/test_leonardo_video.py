from fastapi.testclient import TestClient

from friday import main


client = TestClient(main.app)


def auth_headers(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "test-user")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    from friday.auth import create_session
    return {"Authorization": "Bearer " + create_session("test-user")}


def test_leonardo_provider_reports_missing_api_key(monkeypatch):
    monkeypatch.delenv("LEONARDO_API_KEY", raising=False)
    response = client.get("/trading/video/leonardo/provider", headers=auth_headers(monkeypatch))
    assert response.status_code == 200
    data = response.json()
    assert data["provider"] == "leonardo"
    assert data["configured"] is False
    assert data["public"] is False
    assert data["billing_mode"] == "paid_production_api_credits"


def test_leonardo_create_fails_closed_without_api_key(monkeypatch):
    monkeypatch.delenv("LEONARDO_API_KEY", raising=False)
    response = client.post(
        "/trading/video/leonardo/create",
        json={"prompt": "An original cinematic scene with a robot walking through a neon city", "seconds": 10},
        headers=auth_headers(monkeypatch),
    )
    assert response.status_code == 503
    assert "LEONARDO_API_KEY" in response.json()["detail"]


def test_leonardo_generation_id_parser_supports_v2_job_response():
    assert main._leonardo_generation_id({
        "sdGenerationJob": {"generationId": "generation-123"}
    }) == "generation-123"


def test_leonardo_video_result_reads_completed_motion_mp4():
    state, url, error = main._leonardo_video_result({
        "generations_by_pk": {
            "status": "COMPLETE",
            "generated_images": [{"motionMP4URL": "https://cdn.leonardo.ai/video.mp4"}],
        }
    })
    assert state == "completed"
    assert url == "https://cdn.leonardo.ai/video.mp4"
    assert error is None


def test_leonardo_video_status_requires_server_key(monkeypatch):
    monkeypatch.delenv("LEONARDO_API_KEY", raising=False)
    response = client.post(
        "/trading/video/leonardo/status",
        json={"generation_id": "123456"},
        headers=auth_headers(monkeypatch),
    )
    assert response.status_code == 503


def test_leonardo_auto_video_is_supported_and_reports_model(monkeypatch):
    monkeypatch.setattr(main, "LEONARDO_VIDEO_MODEL", "auto-preset-video")
    monkeypatch.delenv("LEONARDO_API_KEY", raising=False)
    response = client.get("/trading/video/leonardo/provider", headers=auth_headers(monkeypatch))
    assert response.status_code == 200
    assert response.json()["model"] == "auto-preset-video"


def test_leonardo_request_supports_auto_video_twelve_seconds():
    request = main.LeonardoVideoCreateRequest(
        prompt="An original portrait video showing a friendly futuristic assistant hologram",
        seconds=12,
        aspect_ratio="9:16",
    )
    assert request.seconds == 12


def test_leonardo_request_rejects_duration_over_fifteen():
    import pytest
    with pytest.raises(Exception):
        main.LeonardoVideoCreateRequest(
            prompt="An original portrait video showing a friendly futuristic assistant hologram",
            seconds=16,
            aspect_ratio="9:16",
        )
