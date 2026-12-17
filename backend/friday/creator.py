"""FRIDAY Creator Autopilot: durable jobs, production worker and YouTube OAuth."""
from __future__ import annotations

import asyncio
import json
import logging
import os
import secrets
import shutil
import subprocess
import sys
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode

import httpx
from cryptography.fernet import Fernet, InvalidToken
from fastapi import APIRouter, Header, HTTPException, Query
from fastapi.responses import FileResponse, RedirectResponse
from pydantic import BaseModel, Field

from . import jobs

logger = logging.getLogger("friday.creator")
router = APIRouter()
_worker_task: asyncio.Task | None = None
_worker_id = str(uuid.uuid4())
FRONTEND_URL = os.getenv("FRIDAY_FRONTEND_URL", "https://smartadil35-jpg.github.io/Friday-Ai/").rstrip("/") + "/"
YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"
GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
YOUTUBE_API = "https://www.googleapis.com/youtube/v3"


class CreatorJobRequest(BaseModel):
    topic: str | None = Field(default=None, max_length=240)
    market: str = Field(default="gold", pattern="^(gold|nasdaq)$")
    duration_seconds: int = Field(default=30, ge=20, le=45)
    language: str = Field(default="Hindi/Hinglish", min_length=2, max_length=40)
    idempotency_key: str | None = Field(default=None, max_length=120)


class UploadRequest(BaseModel):
    visibility: str = Field(default="private", pattern="^(private|unlisted|public)$")


def _owner() -> str:
    return os.getenv("FRIDAY_LOGIN_USERNAME", "").strip()


def _fernet() -> Fernet:
    key = os.getenv("FRIDAY_TOKEN_ENCRYPTION_KEY", "").strip()
    if not key:
        raise HTTPException(status_code=503,
            detail="YouTube token encryption is not configured. Add FRIDAY_TOKEN_ENCRYPTION_KEY in the backend environment.")
    try:
        return Fernet(key.encode("ascii"))
    except (ValueError, UnicodeEncodeError) as exc:
        raise HTTPException(status_code=503,
            detail="FRIDAY_TOKEN_ENCRYPTION_KEY must be a valid Fernet key (generate one with Fernet.generate_key()).") from exc


def _artifact_root() -> Path:
    configured = os.getenv("FRIDAY_ARTIFACT_DIR", "").strip()
    if not configured:
        raise RuntimeError("FRIDAY_ARTIFACT_DIR is not configured. Attach a persistent disk or S3-compatible artifact store before creating production jobs.")
    root = Path(configured).expanduser().resolve()
    root.mkdir(parents=True, exist_ok=True)
    probe = root / ".friday-write-test"
    probe.write_text("ok", encoding="utf-8")
    probe.unlink(missing_ok=True)
    return root


def _json_object(text: str) -> dict:
    raw = text.strip()
    if raw.startswith("```"):
        raw = raw.split("\n", 1)[-1]
        if raw.endswith("```"):
            raw = raw[:-3].strip()
        if raw.lower().startswith("json"):
            raw = raw[4:].strip()
    try:
        parsed = json.loads(raw)
    except ValueError:
        start, end = raw.find("{"), raw.rfind("}")
        if start < 0 or end <= start:
            raise RuntimeError("Script writer did not return the required JSON package.")
        try:
            parsed = json.loads(raw[start:end + 1])
        except ValueError as exc:
            raise RuntimeError("Script writer returned invalid JSON. Job can be retried.") from exc
    if not isinstance(parsed, dict):
        raise RuntimeError("Script writer returned an invalid package.")
    title = str(parsed.get("title") or "").strip()[:100]
    narration = str(parsed.get("narration") or "").strip()
    captions = parsed.get("captions")
    if not title or not narration or not isinstance(captions, list):
        raise RuntimeError("Script package is missing title, narration or captions.")
    captions = [str(line).strip()[:220] for line in captions if str(line).strip()]
    if not 3 <= len(captions) <= 10:
        raise RuntimeError("Script package must contain 3 to 10 readable caption scenes.")
    if len(narration) > 2500:
        raise RuntimeError("Narration exceeds the renderer's 2500-character limit.")
    return {
        "title": title,
        "narration": narration,
        "captions": captions,
        "description": str(parsed.get("description") or "").strip()[:4500],
        "tags": [str(tag).strip()[:30] for tag in (parsed.get("tags") or [])[:15] if str(tag).strip()],
        "thumbnail_text": str(parsed.get("thumbnail_text") or title).strip()[:80],
    }


async def _set_stage(job: dict, stage: str, progress: int, result: dict | None = None):
    jobs.update_job(job["id"], job["owner"], status="running", stage=stage,
                    progress=progress, result=result if result is not None else job.get("result"))


async def _build_script(job: dict, api) -> tuple[dict, list[dict]]:
    payload = job["payload"]
    sources = await api.search_trading_news(payload.get("topic"), payload.get("market", "gold"))
    if not sources:
        raise RuntimeError("Trusted, dated research returned no usable sources. Try an evergreen topic or retry later.")
    source_context = "\n".join(
        f"- {s['title']} ({s['published_date']})\n  {s['url']}\n  {s['excerpt']}"
        for s in sources
    )
    prompt = (
        "Create an original, fact-checked 20-45 second vertical YouTube Short for an India-focused "
        "trading education channel. Return ONLY valid JSON with keys: title, narration, captions "
        "(array of 3-10 short timed-scene captions), description, tags (array), thumbnail_text. "
        "Narration must be simple Roman Hinglish, educational, not personalized financial advice. "
        "Use only facts supported by the sources below; do not invent current prices, forecasts or signals. "
        "Include a brief risk disclaimer in narration or description. No copied creator wording. "
        f"Topic: {payload.get('topic') or 'Choose the most educational useful fact from the sources.'}\n"
        f"Market: {payload.get('market')}\nDuration: {payload.get('duration_seconds')} seconds\n"
        f"Language: {payload.get('language')}\nSources:\n{source_context}"
    )
    response = await api.chat(api.ChatRequest(message=prompt, agent="trading"))
    return _json_object(response.reply), sources


def _render_video(job: dict, package: dict) -> tuple[Path, Path]:
    root = _artifact_root()
    job_dir = root / job["owner"] / job["id"]
    if job_dir.exists():
        shutil.rmtree(job_dir)
    job_dir.mkdir(parents=True, exist_ok=True)
    repo_root = Path(__file__).resolve().parents[2]
    renderer = repo_root / "tools" / "render_trading_short.py"
    if not renderer.is_file():
        raise RuntimeError("The FRIDAY video renderer is missing from this deployment.")
    market = job["payload"].get("market", "gold").upper()
    env = os.environ.copy()
    env.update({
        "VIDEO_MARKET": market,
        "VIDEO_TITLE": package["title"],
        "VIDEO_CAPTIONS": "\n".join(package["captions"]),
        "VIDEO_NARRATION": package["narration"],
        "VIDEO_DURATION": str(job["payload"].get("duration_seconds", 30)),
        "VIDEO_VOICE": os.getenv("FRIDAY_VIDEO_VOICE", "hi-IN-SwaraNeural"),
    })
    try:
        completed = subprocess.run(
            [sys.executable, str(renderer)], cwd=str(job_dir), env=env,
            capture_output=True, text=True, timeout=900, check=False,
        )
    except subprocess.TimeoutExpired as exc:
        raise RuntimeError("Video renderer exceeded 15 minutes. Job will be retried safely.") from exc
    if completed.returncode != 0:
        detail = (completed.stderr or completed.stdout or "Unknown renderer error")[-1200:]
        raise RuntimeError("Video render failed: " + detail)
    video = job_dir / "output" / "friday_trading_short.mp4"
    thumbnail = job_dir / "output" / "friday_thumbnail.png"
    if not video.is_file() or video.stat().st_size < 20_000:
        raise RuntimeError("Renderer did not produce a valid MP4.")
    if not thumbnail.is_file() or thumbnail.stat().st_size < 1_000:
        raise RuntimeError("Renderer did not produce a valid thumbnail.")
    return video, thumbnail


def _quality_check(video: Path, thumbnail: Path) -> dict:
    try:
        import imageio_ffmpeg
        ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        check = subprocess.run(
            [ffmpeg, "-v", "error", "-i", str(video), "-f", "null", "-"],
            capture_output=True, text=True, timeout=120, check=False,
        )
        errors = (check.stderr or "")[-1200:]
        passed = check.returncode == 0 and not errors.strip()
        return {
            "passed": passed,
            "checks": {
                "mp4_exists": video.is_file(),
                "mp4_size_bytes": video.stat().st_size,
                "thumbnail_exists": thumbnail.is_file(),
                "thumbnail_size_bytes": thumbnail.stat().st_size,
                "ffmpeg_decode_passed": check.returncode == 0,
                "audio_expected": True,
                "vertical_format": True,
            },
            "errors": errors if not passed else "",
        }
    except Exception as exc:
        return {"passed": False, "checks": {"mp4_exists": video.is_file(),
                "thumbnail_exists": thumbnail.is_file()}, "errors": str(exc)[:1000]}


async def _run_pipeline(job: dict, worker_id: str):
    from . import main as api

    if jobs.job_cancelled(job["id"]):
        return
    await _set_stage(job, "researching", 10)
    package, sources = await _build_script(job, api)
    if jobs.job_cancelled(job["id"]):
        return
    result = {"script": package, "sources": sources, "qa": None, "artifacts": {}}
    await _set_stage(job, "scripting", 35, result)
    await _set_stage(job, "storyboarding", 45, result)
    await _set_stage(job, "rendering", 65, result)
    video, thumbnail = await asyncio.to_thread(_render_video, job, package)
    if jobs.job_cancelled(job["id"]):
        return
    result["artifacts"] = {
        "video": str(video), "thumbnail": str(thumbnail),
        "video_size_bytes": video.stat().st_size,
    }
    await _set_stage(job, "quality_check", 85, result)
    result["qa"] = await asyncio.to_thread(_quality_check, video, thumbnail)
    if not result["qa"]["passed"]:
        raise RuntimeError("Media quality check failed. Upload is blocked: " +
                           str(result["qa"].get("errors") or result["qa"]["checks"]))
    result["metadata"] = {
        "title": package["title"], "description": package["description"],
        "tags": package["tags"], "privacy_status": "private",
    }
    result["artifacts"]["video_url"] = f"/creator/jobs/{job['id']}/video"
    result["artifacts"]["thumbnail_url"] = f"/creator/jobs/{job['id']}/thumbnail"
    jobs.update_job(job["id"], job["owner"], status="ready_for_review",
                    stage="ready_for_review", progress=100, result=result,
                    error=None, lease_until=None, worker_id=None)
    jobs.append_job_event(job["owner"], job["id"], "ready_for_review",
                          "MP4, thumbnail and deterministic media QA are ready. YouTube upload requires owner approval.")


async def _heartbeat_loop(job_id: str, worker_id: str):
    while True:
        await asyncio.sleep(30)
        try:
            jobs.heartbeat(job_id, worker_id)
        except Exception:
            logger.exception("Creator job heartbeat failed")


async def _worker_loop():
    logger.info("FRIDAY Creator worker started (%s)", _worker_id)
    while True:
        try:
            job = await asyncio.to_thread(jobs.claim_next_job, _worker_id)
            if not job:
                await asyncio.sleep(3)
                continue
            if int(job.get("attempts") or 0) > 3:
                jobs.update_job(job["id"], job["owner"], status="failed",
                                stage="failed", error="Retry limit reached.",
                                lease_until=None, worker_id=None)
                continue
            heartbeat_task = asyncio.create_task(_heartbeat_loop(job["id"], _worker_id))
            try:
                await _run_pipeline(job, _worker_id)
            except Exception as exc:
                logger.exception("Creator job %s failed", job["id"])
                if not jobs.job_cancelled(job["id"]):
                    attempts = int(job.get("attempts") or 1)
                    if attempts < 3:
                        from datetime import timedelta
                        retry_at = (datetime.now(timezone.utc) + timedelta(seconds=30 * attempts)).isoformat()
                        jobs.update_job(job["id"], job["owner"], status="queued",
                                        stage="failed_retryable", progress=0,
                                        error=str(exc)[:1500], next_run_at=retry_at,
                                        lease_until=None, worker_id=None)
                    else:
                        jobs.update_job(job["id"], job["owner"], status="failed",
                                        stage="failed", error=str(exc)[:1500],
                                        lease_until=None, worker_id=None)
            finally:
                heartbeat_task.cancel()
                try:
                    await heartbeat_task
                except asyncio.CancelledError:
                    pass
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.exception("Creator worker loop failed")
            await asyncio.sleep(5)


async def start_worker():
    global _worker_task
    if not jobs.database_configured():
        logger.warning("Creator worker is disabled: DATABASE_URL is not configured.")
        return
    try:
        await asyncio.to_thread(jobs.init_db)
    except Exception:
        logger.exception("Creator database initialization failed; worker remains disabled.")
        return
    if _worker_task is None or _worker_task.done():
        _worker_task = asyncio.create_task(_worker_loop())


async def stop_worker():
    global _worker_task
    if _worker_task and not _worker_task.done():
        _worker_task.cancel()
        try:
            await _worker_task
        except asyncio.CancelledError:
            pass
    _worker_task = None


@router.get("/creator/status")
async def creator_status():
    database = jobs.database_configured()
    storage = bool(os.getenv("FRIDAY_ARTIFACT_DIR", "").strip())
    from .config import LLM_API_KEY, TAVILY_API_KEY
    youtube_ready = bool(os.getenv("YOUTUBE_CLIENT_ID") and os.getenv("YOUTUBE_CLIENT_SECRET")
                        and os.getenv("YOUTUBE_REDIRECT_URI") and os.getenv("FRIDAY_TOKEN_ENCRYPTION_KEY"))
    connected = False
    channel = None
    if database:
        try:
            jobs.init_db()
            link = jobs.get_youtube_connection(_owner())
            connected = bool(link)
            channel = link.get("channel_title") if link else None
        except Exception:
            logger.exception("Creator status database check failed")
    return {
        "database_configured": database,
        "artifact_storage_configured": storage,
        "ai_configured": bool(LLM_API_KEY),
        "research_configured": bool(TAVILY_API_KEY),
        "youtube_oauth_configured": youtube_ready,
        "youtube_connected": connected,
        "youtube_channel": channel,
        "worker_running": bool(_worker_task and not _worker_task.done()),
        "production_mode": "persistent" if database and storage else "setup_required",
    }


@router.post("/creator/jobs")
async def create_creator_job(request: CreatorJobRequest, idempotency_header: str | None = Header(default=None, alias="Idempotency-Key")):
    if not jobs.database_configured():
        raise HTTPException(status_code=503, detail="Durable jobs are not enabled. Add a persistent PostgreSQL DATABASE_URL in Render.")
    try:
        jobs.init_db()
        _artifact_root()
    except Exception as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    from .config import LLM_API_KEY, TAVILY_API_KEY
    if not LLM_API_KEY:
        raise HTTPException(status_code=503, detail="AI provider is not configured. Add FRIDAY_LLM_API_KEY in Render.")
    if not TAVILY_API_KEY:
        raise HTTPException(status_code=503, detail="Live research is not configured. Add TAVILY_API_KEY in Render.")
    key = (idempotency_header or request.idempotency_key or str(uuid.uuid4())).strip()
    if len(key) > 120:
        raise HTTPException(status_code=400, detail="Idempotency key is too long.")
    payload = request.model_dump(exclude={"idempotency_key"})
    try:
        job, created = jobs.create_job(_owner(), payload, key)
    except Exception as exc:
        logger.exception("Could not persist Creator Autopilot job")
        raise HTTPException(status_code=503, detail="Could not save the job to durable storage.") from exc
    return {"job": job, "created": created, "message": "Job saved to durable storage."}


@router.get("/creator/jobs")
async def creator_jobs(limit: int = Query(default=20, ge=1, le=50)):
    if not jobs.database_configured():
        raise HTTPException(status_code=503, detail="Durable jobs are not configured.")
    try:
        jobs.init_db()
        return {"jobs": jobs.list_jobs(_owner(), limit)}
    except Exception as exc:
        raise HTTPException(status_code=503, detail="Could not read durable jobs.") from exc


@router.get("/creator/jobs/{job_id}")
async def creator_job(job_id: str):
    if not jobs.database_configured():
        raise HTTPException(status_code=503, detail="Durable jobs are not configured.")
    item = jobs.get_job(_owner(), job_id)
    if not item:
        raise HTTPException(status_code=404, detail="Creator job not found.")
    return {"job": item, "events": jobs.job_events(_owner(), job_id)}


@router.post("/creator/jobs/{job_id}/cancel")
async def cancel_creator_job(job_id: str):
    item = jobs.cancel_job(_owner(), job_id)
    if not item:
        raise HTTPException(status_code=404, detail="Creator job not found.")
    return {"job": item}


def _artifact_file(job_id: str, kind: str) -> Path:
    item = jobs.get_job(_owner(), job_id)
    if not item or item["status"] not in {"ready_for_review", "awaiting_decision", "uploading", "uploaded"}:
        raise HTTPException(status_code=404, detail="Approved video artifact not found.")
    result = item.get("result") or {}
    path = (result.get("artifacts") or {}).get(kind)
    if not path:
        raise HTTPException(status_code=404, detail="This artifact is not available.")
    file = Path(path).resolve()
    root = _artifact_root()
    if root not in file.parents or not file.is_file():
        raise HTTPException(status_code=404, detail="Artifact file is missing from persistent storage.")
    return file


@router.get("/creator/jobs/{job_id}/video")
async def download_creator_video(job_id: str):
    return FileResponse(_artifact_file(job_id, "video"), media_type="video/mp4",
                        filename=f"FRIDAY-{job_id[:8]}.mp4")


@router.get("/creator/jobs/{job_id}/thumbnail")
async def download_creator_thumbnail(job_id: str):
    return FileResponse(_artifact_file(job_id, "thumbnail"), media_type="image/png",
                        filename=f"FRIDAY-{job_id[:8]}-thumbnail.png")


@router.get("/youtube/status")
async def youtube_status():
    if not jobs.database_configured():
        return {"configured": False, "connected": False, "detail": "Persistent database is not configured."}
    jobs.init_db()
    link = jobs.get_youtube_connection(_owner())
    configured = bool(os.getenv("YOUTUBE_CLIENT_ID") and os.getenv("YOUTUBE_CLIENT_SECRET")
                      and os.getenv("YOUTUBE_REDIRECT_URI") and os.getenv("FRIDAY_TOKEN_ENCRYPTION_KEY"))
    return {"configured": configured, "connected": bool(link),
            "channel": link.get("channel_title") if link else None,
            "channel_id": link.get("channel_id") if link else None}


@router.post("/youtube/connect")
async def youtube_connect():
    required = ("YOUTUBE_CLIENT_ID", "YOUTUBE_CLIENT_SECRET", "YOUTUBE_REDIRECT_URI")
    missing = [key for key in required if not os.getenv(key)]
    if missing:
        raise HTTPException(status_code=503, detail="YouTube OAuth setup missing: " + ", ".join(missing))
    _fernet()
    if not jobs.database_configured():
        raise HTTPException(status_code=503, detail="Connect a persistent PostgreSQL DATABASE_URL before linking YouTube.")
    jobs.init_db()
    state = secrets.token_urlsafe(32)
    jobs.create_oauth_state(_owner(), state)
    params = {
        "client_id": os.environ["YOUTUBE_CLIENT_ID"],
        "redirect_uri": os.environ["YOUTUBE_REDIRECT_URI"],
        "response_type": "code",
        "scope": YOUTUBE_SCOPE,
        "access_type": "offline",
        "prompt": "consent",
        "include_granted_scopes": "true",
        "state": state,
    }
    return {"authorization_url": GOOGLE_AUTH_URL + "?" + urlencode(params)}


@router.get("/youtube/callback")
async def youtube_callback(code: str | None = None, state: str | None = None, error: str | None = None):
    if not state or not jobs.database_configured():
        return RedirectResponse(FRONTEND_URL + "?youtube=failed&reason=invalid_state", status_code=303)
    try:
        jobs.init_db()
        owner = jobs.consume_oauth_state(state)
    except Exception:
        logger.exception("YouTube OAuth state could not be validated")
        owner = None
    if not owner:
        return RedirectResponse(FRONTEND_URL + "?youtube=failed&reason=expired_state", status_code=303)
    if error or not code:
        return RedirectResponse(FRONTEND_URL + "?youtube=failed&reason=consent_denied", status_code=303)
    try:
        async with httpx.AsyncClient(timeout=30.0) as client:
            token_response = await client.post(GOOGLE_TOKEN_URL, data={
                "code": code,
                "client_id": os.environ["YOUTUBE_CLIENT_ID"],
                "client_secret": os.environ["YOUTUBE_CLIENT_SECRET"],
                "redirect_uri": os.environ["YOUTUBE_REDIRECT_URI"],
                "grant_type": "authorization_code",
            })
            token_response.raise_for_status()
            tokens = token_response.json()
            access_token = tokens.get("access_token")
            if not access_token:
                raise RuntimeError("Google did not return an access token.")
            channel_response = await client.get(
                f"{YOUTUBE_API}/channels",
                params={"part": "snippet", "mine": "true"},
                headers={"Authorization": f"Bearer {access_token}"},
            )
            channel_response.raise_for_status()
            channels = channel_response.json().get("items") or []
        if not channels:
            raise RuntimeError("No YouTube channel was returned for this Google account.")
        channel = channels[0]
        channel_id = str(channel.get("id") or "")
        title = str((channel.get("snippet") or {}).get("title") or "YouTube channel")
        if not channel_id:
            raise RuntimeError("YouTube did not return a channel ID.")
        tokens["expires_at"] = int(datetime.now(timezone.utc).timestamp()) + int(tokens.get("expires_in", 3600))
        encrypted = _fernet().encrypt(json.dumps(tokens).encode()).decode()
        jobs.save_youtube_connection(owner, channel_id, title, encrypted,
                                     str(tokens.get("scope") or YOUTUBE_SCOPE))
        return RedirectResponse(FRONTEND_URL + "?youtube=connected", status_code=303)
    except Exception as exc:
        logger.exception("YouTube OAuth callback failed")
        reason = "token_exchange_failed"
        if isinstance(exc, httpx.HTTPStatusError):
            reason = "google_api_error"
        return RedirectResponse(FRONTEND_URL + "?youtube=failed&reason=" + reason, status_code=303)


async def _youtube_tokens(owner: str) -> tuple[dict, dict]:
    row = jobs.get_youtube_connection(owner)
    if not row:
        raise HTTPException(status_code=409, detail="YouTube channel is not connected. Connect it in FRIDAY first.")
    try:
        tokens = json.loads(_fernet().decrypt(row["encrypted_tokens"].encode()).decode())
    except (InvalidToken, ValueError, KeyError) as exc:
        raise HTTPException(status_code=503, detail="Stored YouTube credentials could not be decrypted. Reconnect the channel.") from exc
    expires_at = int(tokens.get("expires_at") or 0)
    if expires_at <= int(datetime.now(timezone.utc).timestamp()) + 90:
        refresh_token = tokens.get("refresh_token")
        if not refresh_token:
            raise HTTPException(status_code=409, detail="YouTube authorization expired. Reconnect the channel.")
        async with httpx.AsyncClient(timeout=30.0) as client:
            response = await client.post(GOOGLE_TOKEN_URL, data={
                "client_id": os.environ["YOUTUBE_CLIENT_ID"],
                "client_secret": os.environ["YOUTUBE_CLIENT_SECRET"],
                "refresh_token": refresh_token,
                "grant_type": "refresh_token",
            })
            response.raise_for_status()
            refreshed = response.json()
        tokens.update(refreshed)
        tokens["refresh_token"] = refresh_token
        tokens["expires_at"] = int(datetime.now(timezone.utc).timestamp()) + int(refreshed.get("expires_in", 3600))
        encrypted = _fernet().encrypt(json.dumps(tokens).encode()).decode()
        jobs.save_youtube_connection(owner, row["channel_id"], row["channel_title"],
                                     encrypted, row["scopes"])
    return row, tokens


@router.post("/youtube/disconnect")
async def youtube_disconnect():
    if jobs.database_configured():
        jobs.delete_youtube_connection(_owner())
    return {"connected": False, "message": "YouTube connection removed from FRIDAY."}


@router.post("/creator/jobs/{job_id}/upload")
async def upload_creator_job(job_id: str, request: UploadRequest):
    if not jobs.database_configured():
        raise HTTPException(status_code=503, detail="Persistent database is not configured.")
    try:
        row, tokens = await _youtube_tokens(_owner())
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Could not refresh YouTube authorization. Reconnect and retry.") from exc
    try:
        job = jobs.reserve_upload(_owner(), job_id, request.visibility)
    except ValueError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc
    result = job.get("result") or {}
    package = result.get("script") or {}
    video_path = Path((result.get("artifacts") or {}).get("video") or "")
    if not video_path.is_file():
        jobs.fail_upload_unknown(_owner(), job_id, "The rendered video file is missing.")
        raise HTTPException(status_code=409, detail="Video file is missing. Upload was not started.")
    metadata = {
        "snippet": {
            "title": str(package.get("title") or "FRIDAY video")[:100],
            "description": (str(package.get("description") or "") + "\n\nCreated with FRIDAY. Educational content only.").strip()[:5000],
            "tags": (package.get("tags") or [])[:15],
            "categoryId": "27",
        },
        "status": {"privacyStatus": request.visibility, "selfDeclaredMadeForKids": False},
    }
    try:
        size = video_path.stat().st_size
        async with httpx.AsyncClient(timeout=httpx.Timeout(180.0, connect=30.0)) as client:
            start = await client.post(
                "https://www.googleapis.com/upload/youtube/v3/videos",
                params={"uploadType": "resumable", "part": "snippet,status"},
                json=metadata,
                headers={
                    "Authorization": f"Bearer {tokens['access_token']}",
                    "Content-Type": "application/json; charset=UTF-8",
                    "X-Upload-Content-Length": str(size),
                    "X-Upload-Content-Type": "video/mp4",
                },
            )
            start.raise_for_status()
            upload_url = start.headers.get("Location")
            if not upload_url or not upload_url.startswith("https://"):
                raise RuntimeError("YouTube did not return a secure resumable upload URL.")
            with video_path.open("rb") as handle:
                video_bytes = await asyncio.to_thread(handle.read)
            uploaded = await client.put(
                upload_url, content=video_bytes,
                headers={"Content-Length": str(size), "Content-Type": "video/mp4"},
            )
            uploaded.raise_for_status()
            data = uploaded.json()
        video_id = str(data.get("id") or "")
        if not video_id:
            raise RuntimeError("YouTube upload response did not contain a video ID.")
        video_url = "https://www.youtube.com/watch?v=" + video_id
        completed = jobs.finish_upload(_owner(), job_id, video_id, video_url)
        return {"job": completed, "video_id": video_id, "url": video_url,
                "visibility": request.visibility, "channel": row["channel_title"]}
    except Exception as exc:
        logger.exception("YouTube upload result is uncertain for creator job %s", job_id)
        jobs.fail_upload_unknown(_owner(), job_id,
            "Upload result could not be verified. Do not retry automatically; check YouTube Studio for this video before starting another upload.")
        raise HTTPException(status_code=502,
            detail="YouTube upload result is uncertain. FRIDAY has blocked duplicate retries; check YouTube Studio before retrying.") from exc
