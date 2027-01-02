"""Owner-managed video library and scheduled YouTube publishing."""
from __future__ import annotations

import os
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

from fastapi import APIRouter, File, Form, Header, HTTPException, UploadFile
from sqlalchemy import select

from .auth import verify_session
from .database import (
    create_job, get_engine, json_safe_job, list_jobs, require_durable_database,
    utcnow, youtube_connections,
)
from .creator_storage import presigned_url, upload_file

router = APIRouter(prefix="/creator/library", tags=["Creator Video Library"])
MAX_VIDEO_BYTES = 256 * 1024 * 1024


def _owner(authorization: str | None) -> str:
    token = authorization[7:].strip() if authorization and authorization.lower().startswith("bearer ") else ""
    if not verify_session(token):
        raise HTTPException(status_code=401, detail="Login required or session expired.")
    return os.getenv("FRIDAY_LOGIN_USERNAME", "").strip()


@router.get("")
async def list_library(authorization: str | None = Header(default=None), limit: int = 50):
    owner = _owner(authorization)
    require_durable_database()
    if not 1 <= limit <= 100:
        raise HTTPException(status_code=400, detail="limit must be between 1 and 100.")
    jobs = [row for row in list_jobs(owner, limit) if (row.get("request_json") or {}).get("manual_upload")]
    items = []
    for row in jobs:
        item = json_safe_job(row)
        key = ((row.get("result_json") or {}).get("artifacts") or {}).get("video")
        if key:
            try:
                item["preview_url"] = presigned_url(key, 3600)
            except Exception:
                item["preview_url"] = None
        items.append(item)
    return {"videos": items}


@router.post("/upload", status_code=202)
async def upload_and_schedule_video(
    file: UploadFile = File(...),
    title: str = Form(..., min_length=1, max_length=100),
    description: str = Form(..., min_length=1, max_length=4900),
    tags: str = Form(""),
    visibility: str = Form("private", pattern="^(private|unlisted|public)$"),
    scheduled_at: str = Form(...),
    authorization: str | None = Header(default=None),
):
    """Store an owner-created MP4 privately and queue YouTube upload for its due time."""
    owner = _owner(authorization)
    require_durable_database()
    title = title.strip()
    if not title:
        raise HTTPException(status_code=422, detail="Video title is required.")
    if not (file.filename or "").lower().endswith(".mp4"):
        raise HTTPException(status_code=415, detail="Only MP4 video files are supported.")
    if file.content_type not in {"video/mp4", "application/mp4", "application/octet-stream"}:
        raise HTTPException(status_code=415, detail="Upload must be an MP4 video.")
    try:
        due = datetime.fromisoformat(scheduled_at.replace("Z", "+00:00"))
    except ValueError as exc:
        raise HTTPException(status_code=422, detail="scheduled_at must be an ISO-8601 date/time with timezone offset.") from exc
    if due.tzinfo is None or due.utcoffset() is None:
        raise HTTPException(status_code=422, detail="scheduled_at must include a timezone offset, for example +05:30.")
    due = due.astimezone(timezone.utc)
    now = utcnow()
    if due < now:
        raise HTTPException(status_code=422, detail="Scheduled upload time must be in the future.")
    with get_engine().connect() as conn:
        connected = conn.execute(select(youtube_connections.c.owner_id).where(
            youtube_connections.c.owner_id == owner
        )).first()
    if not connected:
        raise HTTPException(status_code=409, detail="Connect your YouTube channel in FRIDAY before scheduling an upload.")

    job_id = str(uuid4())
    with tempfile.TemporaryDirectory(prefix="friday-library-") as temp_dir:
        local = Path(temp_dir) / "video.mp4"
        size = 0
        with local.open("wb") as target:
            while True:
                chunk = await file.read(1024 * 1024)
                if not chunk:
                    break
                size += len(chunk)
                if size > MAX_VIDEO_BYTES:
                    raise HTTPException(status_code=413, detail="Video exceeds the 256 MB upload limit.")
                target.write(chunk)
        if size < 1024:
            raise HTTPException(status_code=422, detail="Video file is empty or invalid.")
        key = f"friday/library/{owner}/{job_id}/video.mp4"
        try:
            upload_file(local, key, "video/mp4")
        except Exception as exc:
            raise HTTPException(status_code=503, detail="Could not store video in FRIDAY media storage. Check S3/R2 configuration.") from exc
    tag_list = [tag.strip()[:40] for tag in tags.split(",") if tag.strip()][:15]
    due_iso = due.isoformat()
    result = {
        "title": title,
        "description": description.strip(),
        "tags": tag_list,
        "artifacts": {"video": key},
        "approval": {
            "decision": "scheduled",
            "auto_upload_enabled": True,
            "visibility": visibility,
            "requested_at": now.isoformat(),
            "due_at": due_iso,
            "upload_status": "scheduled",
            "upload_attempts": 0,
        },
    }
    row = create_job({
        "id": job_id,
        "owner_id": owner,
        "status": "awaiting_decision",
        "stage": "scheduled",
        "request_json": {
            "manual_upload": True,
            "visibility": visibility,
            "scheduled_at": due_iso,
            "filename": Path(file.filename or "video.mp4").name[:180],
        },
        "result_json": result,
        "error": None,
        "attempts": 0,
        "cancel_requested": False,
        "idempotency_key": "manual-video-" + job_id,
        "created_at": now,
        "updated_at": now,
        "started_at": None,
        "finished_at": None,
    })
    return {
        "video": json_safe_job(row),
        "preview_url": presigned_url(key, 3600),
        "message": "Video safely stored. FRIDAY will upload it at the scheduled time when the worker runs.",
    }
