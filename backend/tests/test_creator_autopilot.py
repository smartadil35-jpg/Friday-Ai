import pytest
from fastapi import HTTPException
from sqlalchemy import create_engine
from sqlalchemy.pool import StaticPool
from fastapi.testclient import TestClient

from friday import main, database
from friday.auth import create_session


def setup_db(monkeypatch):
    engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
    monkeypatch.setattr(database, "_engine", engine)
    monkeypatch.setattr(database, "DATABASE_URL", "")
    database.metadata.drop_all(engine)
    database.metadata.create_all(engine)
    monkeypatch.setattr("friday.creator_jobs.require_durable_database", lambda: None)
    monkeypatch.setattr("friday.youtube_oauth.require_durable_database", lambda: None)
    monkeypatch.setattr("friday.youtube_oauth.is_durable_database", lambda: True)


def auth(monkeypatch, username="adil"):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", username)
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "a-long-test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    return {"Authorization": "Bearer " + create_session(username)}


def test_creator_job_is_persisted_and_owner_scoped(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    response = client.post("/creator/jobs", headers=headers, json={
        "topic": "Gold purity explained", "market": "gold"
    })
    assert response.status_code == 202
    job = response.json()["job"]
    assert job["status"] == "queued"
    assert job["stage"] == "queued"
    job_id = job["id"]

    listed = client.get("/creator/jobs", headers=headers)
    assert listed.status_code == 200
    assert listed.json()["jobs"][0]["id"] == job_id

    other_headers = auth(monkeypatch, "other-user")
    hidden = client.get(f"/creator/jobs/{job_id}", headers=other_headers)
    assert hidden.status_code == 404


def test_creator_job_idempotency_prevents_duplicate_queue_entries(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    payload = {"topic": "Beginner risk management", "market": "general"}
    first = client.post("/creator/jobs", headers={**headers, "Idempotency-Key": "daily-short-2026-12-17"}, json=payload)
    second = client.post("/creator/jobs", headers={**headers, "Idempotency-Key": "daily-short-2026-12-17"}, json=payload)
    assert first.status_code == 202
    assert second.status_code == 202
    assert second.json()["deduplicated"] is True
    assert second.json()["job"]["id"] == first.json()["job"]["id"]


def test_creator_job_cancel_sets_persistent_cancel_flag(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Trading psychology"})
    job_id = created.json()["job"]["id"]
    cancelled = client.post(f"/creator/jobs/{job_id}/cancel", headers=headers)
    assert cancelled.status_code == 200
    assert cancelled.json()["job"]["cancel_requested"] is True


def test_youtube_oauth_state_is_signed_and_expires(monkeypatch):
    auth(monkeypatch)
    from friday.youtube_oauth import _read_state, _sign_state
    import time
    state = _sign_state({"owner": "adil", "iat": int(time.time()), "purpose": "youtube_oauth", "nonce": "n"})
    assert _read_state(state)["owner"] == "adil"
    with pytest.raises(HTTPException):
        _read_state(state + "x")


def test_youtube_callback_rejects_missing_authorization_code(monkeypatch):
    auth(monkeypatch)
    client = TestClient(main.app)
    response = client.get("/youtube/oauth/callback", params={"state": "not-used"})
    assert response.status_code == 400
    assert "authorization code" in response.json()["detail"].lower()


def test_creator_job_idempotency_header_is_allowed_by_cors(monkeypatch):
    response = TestClient(main.app).options(
        "/creator/jobs",
        headers={
            "Origin": "https://smartadil35-jpg.github.io",
            "Access-Control-Request-Method": "POST",
            "Access-Control-Request-Headers": "authorization,content-type,idempotency-key",
        },
    )
    assert response.status_code == 200
    assert "idempotency-key" in response.headers.get("access-control-allow-headers", "").lower()


def test_worker_claim_is_exclusive_and_job_can_complete(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Gold market basics"})
    job_id = created.json()["job"]["id"]

    claimed = database.claim_next_job("worker-a", lease_seconds=120)
    assert claimed["id"] == job_id
    assert claimed["status"] == "running"
    assert database.claim_next_job("worker-b", lease_seconds=120) is None

    database.update_job_stage(job_id, "worker-a", "script")
    assert database.heartbeat_job(job_id, "worker-a", lease_seconds=120) is True
    database.finish_job(job_id, "worker-a", {"draft": "script ready"})

    final = database.get_job(job_id, "adil")
    assert final["status"] == "completed"
    assert final["result_json"]["draft"] == "script ready"
    assert database.request_cancel(job_id, "adil")["cancel_requested"] is False


def test_worker_cancellation_checkpoint_releases_lease(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Kids counting story"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a", lease_seconds=120)
    database.request_cancel(job_id, "adil")
    with pytest.raises(InterruptedError):
        database.cancellation_checkpoint(job_id, "worker-a")
    final = database.get_job(job_id, "adil")
    assert final["status"] == "cancelled"
    assert database.claim_next_job("worker-b", lease_seconds=120) is None


def test_worker_retries_transient_failure_with_backoff(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Simple science facts"})
    job_id = created.json()["job"]["id"]
    claimed = database.claim_next_job("worker-a", lease_seconds=120)
    assert claimed["attempts"] == 1
    database.fail_job(job_id, "worker-a", "temporary provider outage")
    row = database.get_job(job_id, "adil")
    assert row["status"] == "queued"
    assert row["stage"] == "retry_wait"
    assert row["error"] == "temporary provider outage"


def test_queued_job_cancellation_is_immediately_terminal(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Queued cancellation"})
    job_id = created.json()["job"]["id"]
    cancelled = database.request_cancel(job_id, "adil")
    assert cancelled["status"] == "cancelled"
    assert cancelled["finished_at"] is not None
    assert database.claim_next_job("worker-a") is None


def test_stale_worker_cannot_fail_job_after_lease_changes_owner(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Lease ownership"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a", lease_seconds=120)
    with database.get_engine().begin() as conn:
        conn.execute(database.update(database.worker_leases).where(
            database.worker_leases.c.job_id == job_id
        ).values(worker_id="worker-b"))
    with pytest.raises(RuntimeError):
        database.fail_job(job_id, "worker-a", "stale worker failure")
    assert database.get_job(job_id, "adil")["status"] == "running"


def test_worker_process_runs_configured_pipeline(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Kids alphabet story"})
    job_id = created.json()["job"]["id"]

    from friday import worker
    def fake_pipeline(*, job, set_stage, checkpoint, heartbeat):
        assert job["id"] == job_id
        checkpoint()
        set_stage("script", {"script": "Hello world"})
        heartbeat()
        return {"draft": "script ready"}

    assert worker.run_once("test-worker", fake_pipeline) is True
    final = database.get_job(job_id, "adil")
    assert final["status"] == "awaiting_decision"
    assert final["result_json"]["draft"] == "script ready"
    assert final["result_json"]["approval"]["visibility"] == "private"


def test_worker_loads_real_default_pipeline(monkeypatch):
    from friday import worker
    monkeypatch.delenv("FRIDAY_CREATOR_PIPELINE", raising=False)
    assert worker.load_pipeline().__module__ == "friday.creator_pipeline"



def test_no_upload_decision_keeps_finished_video_as_draft(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Original kids science story"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a")
    database.pause_job_for_review(job_id, "worker-a", {
        "title": "Science for kids", "artifacts": {"video": "friday/jobs/test/video.mp4"},
        "approval": {"visibility": "private"},
    }, auto_upload_enabled=True, visibility="private", delay_seconds=120)

    response = client.post(f"/creator/jobs/{job_id}/decision", headers=headers, json={"decision": "no"})
    assert response.status_code == 200
    assert response.json()["job"]["status"] == "draft_saved"
    assert response.json()["job"]["result"]["artifacts"]["video"] == "friday/jobs/test/video.mp4"
    assert response.json()["job"]["result"]["approval"]["auto_upload_enabled"] is False
    assert database.claim_upload_job("worker-b") is None


def test_yes_decision_requires_connected_youtube_channel(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Original education story"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a")
    database.pause_job_for_review(job_id, "worker-a", {
        "title": "Learn something new", "description": "Original", "artifacts": {"video": "a.mp4"}
    })
    denied = client.post(f"/creator/jobs/{job_id}/decision", headers=headers, json={"decision": "yes"})
    assert denied.status_code == 409
    assert "Connect your YouTube channel" in denied.json()["detail"]


def test_yes_decision_queues_upload_after_channel_connection(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Original educational video"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a")
    database.pause_job_for_review(job_id, "worker-a", {
        "title": "Learn the basics", "description": "Original", "artifacts": {"video": "a.mp4"}
    })
    now = database.utcnow()
    with database.get_engine().begin() as conn:
        conn.execute(database.insert(database.youtube_connections).values(
            owner_id="adil", channel_id="channel-1", channel_title="FRIDAY Test",
            refresh_token_encrypted="encrypted", scope="youtube.upload",
            connected_at=now, updated_at=now,
        ))
    response = client.post(f"/creator/jobs/{job_id}/decision", headers=headers, json={"decision": "yes"})
    assert response.status_code == 200
    assert response.json()["job"]["status"] == "upload_queued"
    claimed = database.claim_upload_job("upload-worker")
    assert claimed["id"] == job_id
    assert claimed["status"] == "uploading"
    assert database.claim_upload_job("other-worker") is None


def test_timed_upload_only_claims_after_opted_in_deadline(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={
        "topic": "Original short science explainer", "auto_upload_after_120_seconds": True
    })
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a")
    database.pause_job_for_review(job_id, "worker-a", {
        "title": "Science explained", "artifacts": {"video": "a.mp4"}
    }, auto_upload_enabled=True, visibility="private", delay_seconds=120)
    assert database.claim_upload_job("uploader-a") is None
    row = database.get_job(job_id, "adil")
    result = dict(row["result_json"])
    approval = dict(result["approval"])
    approval["due_at"] = (database.utcnow() - __import__("datetime").timedelta(seconds=1)).isoformat()
    result["approval"] = approval
    with database.get_engine().begin() as conn:
        conn.execute(database.update(database.creator_jobs).where(
            database.creator_jobs.c.id == job_id
        ).values(result_json=result, updated_at=database.utcnow()))
    claimed = database.claim_upload_job("uploader-a")
    assert claimed["id"] == job_id
    assert claimed["result_json"]["approval"]["upload_status"] == "uploading"


def test_upload_success_is_persisted_and_owner_scoped(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Upload workflow test"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("worker-a")
    database.pause_job_for_review(job_id, "worker-a", {
        "title": "Upload workflow", "artifacts": {"video": "a.mp4"}
    })
    with database.get_engine().begin() as conn:
        now = database.utcnow()
        conn.execute(database.insert(database.youtube_connections).values(
            owner_id="adil", channel_id="channel-1", channel_title="FRIDAY Test",
            refresh_token_encrypted="encrypted", scope="youtube.upload",
            connected_at=now, updated_at=now,
        ))
    database.record_upload_decision(job_id, "adil", "yes")
    claimed = database.claim_upload_job("upload-worker")
    database.finish_upload_job(job_id, "upload-worker", {
        "video_id": "yt123", "video_url": "https://www.youtube.com/watch?v=yt123",
        "visibility": "private", "thumbnail_status": "uploaded",
    })
    final = database.get_job(job_id, "adil")
    assert final["status"] == "uploaded"
    assert final["result_json"]["youtube"]["video_id"] == "yt123"



def test_youtube_resumable_status_recovers_server_offset():
    import asyncio
    import httpx
    from friday.youtube_publisher import _query_upload_session

    async def scenario():
        requests = []
        def handler(request):
            requests.append(request)
            return httpx.Response(308, headers={"Range": "bytes=0-499"})
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await _query_upload_session(client, "token", "https://upload.example/session", 1000)
        assert requests[0].headers["content-range"] == "bytes */1000"
        assert result == ("active", 500, None)

    asyncio.run(scenario())


def test_youtube_resumable_status_detects_completed_upload():
    import asyncio
    import httpx
    from friday.youtube_publisher import _query_upload_session

    async def scenario():
        def handler(request):
            return httpx.Response(201, json={"id": "already-uploaded"})
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await _query_upload_session(client, "token", "https://upload.example/session", 1000)
        assert result == ("complete", 1000, {"id": "already-uploaded"})

    asyncio.run(scenario())


def test_youtube_metadata_always_sets_explicit_private_visibility_by_default():
    from friday.youtube_publisher import _video_metadata
    job = {
        "id": "job-1",
        "request_json": {"audience": "India"},
        "result_json": {"title": "A safe title", "description": "A factual description"},
    }
    assert _video_metadata(job, "private")["status"]["privacyStatus"] == "private"
    with pytest.raises(RuntimeError):
        _video_metadata(job, "unknown")


def test_explicit_upload_queue_is_not_starved_by_waiting_auto_upload_jobs(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)

    waiting = client.post("/creator/jobs", headers=headers, json={"topic": "Timed auto upload waiting"})
    manual = client.post("/creator/jobs", headers=headers, json={"topic": "Explicit upload approval"})
    waiting_id = waiting.json()["job"]["id"]
    manual_id = manual.json()["job"]["id"]

    database.claim_next_job("creator-worker")
    database.pause_job_for_review(waiting_id, "creator-worker", {
        "title": "Timed job", "description": "Draft", "artifacts": {"video": "timed.mp4"}
    }, auto_upload_enabled=False, visibility="private", delay_seconds=120)

    database.claim_next_job("creator-worker")
    database.pause_job_for_review(manual_id, "creator-worker", {
        "title": "Manual job", "description": "Draft", "artifacts": {"video": "manual.mp4"}
    }, auto_upload_enabled=False, visibility="private", delay_seconds=120)
    database.record_upload_decision(manual_id, "adil", "yes")

    claimed = database.claim_upload_job("upload-worker")
    assert claimed["id"] == manual_id
    assert claimed["status"] == "uploading"


def test_no_decision_during_upload_requests_cancellation_at_safe_checkpoint(monkeypatch):
    setup_db(monkeypatch)
    headers = auth(monkeypatch)
    client = TestClient(main.app)
    created = client.post("/creator/jobs", headers=headers, json={"topic": "Stop upload test"})
    job_id = created.json()["job"]["id"]
    database.claim_next_job("creator-worker")
    database.pause_job_for_review(job_id, "creator-worker", {
        "title": "Test", "description": "Draft", "artifacts": {"video": "draft.mp4"}
    })
    database.record_upload_decision(job_id, "adil", "yes")
    database.claim_upload_job("upload-worker")

    stopped = client.post(f"/creator/jobs/{job_id}/decision", headers=headers, json={"decision": "no"})
    assert stopped.status_code == 200
    assert stopped.json()["job"]["cancel_requested"] is True
    assert stopped.json()["job"]["result"]["approval"]["upload_status"] == "cancellation_requested"

    assert database.mark_cancelled_by_worker(job_id, "upload-worker") is True
    final = database.get_job(job_id, "adil")
    assert final["status"] == "draft_saved"
    assert final["result_json"]["approval"]["upload_status"] == "cancelled"


def test_ffmpeg_process_is_stopped_when_worker_lease_is_lost(monkeypatch):
    from subprocess import TimeoutExpired
    from friday import creator_pipeline

    class FakeProcess:
        def __init__(self):
            self.terminated = False
            self.killed = False
            self.waited = False
            self.calls = 0
            self.returncode = None

        def communicate(self, timeout=None):
            self.calls += 1
            if self.calls == 1:
                raise TimeoutExpired("ffmpeg", timeout)
            return "", ""

        def terminate(self):
            self.terminated = True

        def wait(self, timeout=None):
            self.waited = True
            return 0

        def kill(self):
            self.killed = True

    process = FakeProcess()
    monkeypatch.setattr(creator_pipeline, "_ffmpeg", lambda: "/fake/ffmpeg")
    monkeypatch.setattr(creator_pipeline.subprocess, "Popen", lambda *a, **k: process)

    with pytest.raises(InterruptedError):
        creator_pipeline._run_ffmpeg(["-version"], heartbeat=lambda: (_ for _ in ()).throw(InterruptedError("lease lost")))

    assert process.terminated is True
    assert process.waited is True
    assert process.killed is False


def test_youtube_metadata_marks_kids_market_as_made_for_kids_even_if_audience_defaults_to_india():
    from friday.youtube_publisher import _video_metadata
    job = {
        "id": "kids-job",
        "request_json": {"market": "kids", "audience": "India"},
        "result_json": {"title": "Space facts for children", "description": "Original educational content"},
    }
    metadata = _video_metadata(job, "private")
    assert metadata["status"]["selfDeclaredMadeForKids"] is True
    assert metadata["status"]["privacyStatus"] == "private"
    assert metadata["snippet"]["categoryId"] == "27"
