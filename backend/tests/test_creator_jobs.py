from datetime import timedelta

import pytest

from friday import jobs


def configure_db(monkeypatch, tmp_path):
    monkeypatch.setenv("DATABASE_URL", f"sqlite:///{tmp_path}/friday-test.db")
    jobs.init_db()


def test_create_job_is_durable_and_idempotent(monkeypatch, tmp_path):
    configure_db(monkeypatch, tmp_path)
    payload = {"topic": "Gold hallmark basics", "market": "gold"}
    first, created = jobs.create_job("owner", payload, "request-123")
    second, created_again = jobs.create_job("owner", payload, "request-123")

    assert created is True
    assert created_again is False
    assert first["id"] == second["id"]
    assert first["status"] == "queued"
    assert jobs.get_job("owner", first["id"])["payload"] == payload


def test_worker_claims_job_and_reclaims_expired_lease(monkeypatch, tmp_path):
    configure_db(monkeypatch, tmp_path)
    item, _ = jobs.create_job("owner", {"topic": "Test"}, "lease-test")
    claimed = jobs.claim_next_job("worker-one")
    assert claimed["id"] == item["id"]
    assert claimed["status"] == "running"
    assert claimed["attempts"] == 1

    # Simulate a server restart after the lease expires.
    from datetime import datetime, timezone
    expired = (datetime.now(timezone.utc) - timedelta(minutes=1)).isoformat()
    jobs.update_job(item["id"], "owner", lease_until=expired)
    reclaimed = jobs.claim_next_job("worker-two")
    assert reclaimed["id"] == item["id"]
    assert reclaimed["attempts"] == 2
    assert reclaimed["worker_id"] == "worker-two"


def test_cancelled_jobs_are_not_claimed(monkeypatch, tmp_path):
    configure_db(monkeypatch, tmp_path)
    item, _ = jobs.create_job("owner", {"topic": "Cancel me"}, "cancel-test")
    cancelled = jobs.cancel_job("owner", item["id"])
    assert cancelled["status"] == "cancelled"
    assert jobs.claim_next_job("worker") is None


def test_upload_requires_ready_job_and_passed_qa(monkeypatch, tmp_path):
    configure_db(monkeypatch, tmp_path)
    item, _ = jobs.create_job("owner", {"topic": "Upload"}, "upload-test")
    with pytest.raises(ValueError, match="quality-approved"):
        jobs.reserve_upload("owner", item["id"], "private")

    jobs.update_job(item["id"], "owner", status="ready_for_review",
                    stage="ready_for_review",
                    result={"qa": {"passed": False}})
    with pytest.raises(ValueError, match="Quality check"):
        jobs.reserve_upload("owner", item["id"], "private")

    jobs.update_job(item["id"], "owner", result={"qa": {"passed": True}})
    reserved = jobs.reserve_upload("owner", item["id"], "private")
    assert reserved["upload_state"] == "uploading"
    with pytest.raises(ValueError, match="already has an upload attempt"):
        jobs.reserve_upload("owner", item["id"], "private")


def test_owner_scoping_and_oauth_state_is_one_time(monkeypatch, tmp_path):
    configure_db(monkeypatch, tmp_path)
    item, _ = jobs.create_job("adil", {"topic": "Private"}, "owner-scope")
    assert jobs.get_job("someone-else", item["id"]) is None

    jobs.create_oauth_state("adil", "random-state")
    assert jobs.consume_oauth_state("random-state") == "adil"
    assert jobs.consume_oauth_state("random-state") is None


def test_creator_script_parser_requires_complete_package():
    from friday.creator import _json_object

    package = _json_object(
        '{"title":"Gold basics","narration":"Hallmark check karo.","'
        '"captions":["Gold purity samjho","BIS hallmark dekho","HUID verify karo"],'
        '"description":"Educational only","tags":["gold","education"]}'
    )
    assert package["title"] == "Gold basics"
    assert len(package["captions"]) == 3
    with pytest.raises(RuntimeError, match="3 to 10"):
        _json_object('{"title":"Bad","narration":"Short","captions":["Only one"]}')
