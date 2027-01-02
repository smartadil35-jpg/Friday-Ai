"""Owner-managed video library and scheduled YouTube publishing."""
from __future__ import annotations

import base64
import json
import os
import subprocess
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
from .config import LLM_API_KEY, LLM_BASE_URL, LLM_MODEL
import imageio_ffmpeg
import httpx

router = APIRouter(prefix="/creator/library", tags=["Creator Video Library"])
MAX_VIDEO_BYTES = 256 * 1024 * 1024

async def _generate_video_metadata(video_path: Path, filename: str) -> dict:
    """Generate metadata from sampled frames using FRIDAY's configured vision-capable model."""
    if not LLM_API_KEY:
        raise HTTPException(status_code=503, detail="Configure FRIDAY's server-side AI provider before automatic video SEO can run.")
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    with tempfile.TemporaryDirectory(prefix="friday-video-frames-") as frame_dir:
        pattern = str(Path(frame_dir) / "frame_%02d.jpg")
        try:
            subprocess.run(
                [ffmpeg, "-hide_banner", "-loglevel", "error", "-i", str(video_path),
                 "-vf", "fps=1/8,scale=640:-2", "-frames:v", "4", "-q:v", "5", pattern],
                check=True, capture_output=True, timeout=90,
            )
        except (OSError, subprocess.SubprocessError) as exc:
            raise HTTPException(status_code=422, detail="FRIDAY could not inspect the uploaded video frames.") from exc
        frames = sorted(Path(frame_dir).glob("frame_*.jpg"))
        if not frames:
            raise HTTPException(status_code=422, detail="No readable video frames were found.")
        content = [{"type": "text", "text": (
            "Analyse these sampled frames from a user-created YouTube video. Create accurate SEO metadata based ONLY on visible evidence. "
            "Do not invent speech, people, events, claims, names or facts. Return only JSON with keys title (max 100 chars), "
            "description (max 4900 chars), tags (array of at most 15 relevant tags, each max 40 chars). "
            "Use language matching visible text; if unclear use concise English. Filename for weak context only: "
            + Path(filename).name[:180]
        )}]
        for frame in frames:
            encoded = base64.b64encode(frame.read_bytes()).decode("ascii")
            content.append({"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + encoded, "detail": "low"}})
    payload = {
        "model": "openrouter/free" if "openrouter.ai" in LLM_BASE_URL.lower() else LLM_MODEL,
        "messages": [{"role": "user", "content": content}],
        "max_tokens": 900,
        "response_format": {"type": "json_object"},
    }
    try:
        async with httpx.AsyncClient(timeout=httpx.Timeout(90.0, connect=15.0)) as client:
            response = await client.post(
                f"{LLM_BASE_URL.rstrip('/')}/chat/completions",
                json=payload, headers={"Authorization": f"Bearer {LLM_API_KEY}"},
            )
            response.raise_for_status()
            raw = response.json()["choices"][0]["message"]["content"]
        if isinstance(raw, list):
            raw = "".join(part.get("text", "") for part in raw if isinstance(part, dict))
        metadata = json.loads(raw)
        title = str(metadata.get("title") or "").strip()[:100]
        description = str(metadata.get("description") or "").strip()[:4900]
        tags = [str(tag).strip()[:40] for tag in (metadata.get("tags") or []) if str(tag).strip()][:15]
        if not title or not description:
            raise ValueError("AI returned incomplete video metadata")
        return {"title": title, "description": description, "tags": tags}
    except (httpx.HTTPError, KeyError, IndexError, TypeError, ValueError) as exc:
        raise HTTPException(status_code=502, detail="Automatic video SEO failed. Check that FRIDAY's configured AI model supports image input, then retry.") from exc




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
    visibility: str = Form("private", pattern="^(private|unlisted|public)$"),
    scheduled_at: str = Form(...),
    authorization: str | None = Header(default=None),
):
    """Store an owner-created MP4 privately and queue YouTube upload for its due time."""
    owner = _owner(authorization)
    require_durable_database()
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
        metadata = await _generate_video_metadata(local, file.filename or "video.mp4")
        key = f"friday/library/{owner}/{job_id}/video.mp4"
        try:
            upload_file(local, key, "video/mp4")
        except Exception as exc:
            raise HTTPException(status_code=503, detail="Could not store video in FRIDAY media storage. Check S3/R2 configuration.") from exc
    due_iso = due.isoformat()
    result = {
        **metadata,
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
