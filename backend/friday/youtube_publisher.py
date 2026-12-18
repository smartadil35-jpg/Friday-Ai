"""Private-by-default YouTube resumable publisher for Creator Autopilot."""
from __future__ import annotations

import asyncio
import json
import logging
import os
import tempfile
from pathlib import Path

import httpx

from .creator_storage import download_file
from .database import get_engine, select, update, utcnow, youtube_connections
from .youtube_oauth import GOOGLE_TOKEN, _fernet

logger = logging.getLogger("friday.youtube_publisher")
YOUTUBE_UPLOAD = "https://www.googleapis.com/upload/youtube/v3/videos"
YOUTUBE_THUMBNAIL = "https://www.googleapis.com/upload/youtube/v3/thumbnails/set"
CHUNK_SIZE = 8 * 1024 * 1024


def _connection(owner_id: str) -> dict:
    with get_engine().connect() as conn:
        row = conn.execute(select(youtube_connections).where(
            youtube_connections.c.owner_id == owner_id
        )).mappings().first()
    if not row:
        raise RuntimeError("YouTube channel is not connected. Connect it in FRIDAY before approving upload.")
    return dict(row)


async def _access_token(owner_id: str) -> str:
    row = _connection(owner_id)
    try:
        refresh_token = _fernet().decrypt(row["refresh_token_encrypted"].encode()).decode()
    except Exception as exc:
        raise RuntimeError("Stored YouTube refresh token could not be decrypted. Reconnect the channel.") from exc
    client_id = os.getenv("YOUTUBE_CLIENT_ID", "").strip()
    client_secret = os.getenv("YOUTUBE_CLIENT_SECRET", "").strip()
    if not client_id or not client_secret:
        raise RuntimeError("YouTube OAuth client credentials are missing from the server.")
    async with httpx.AsyncClient(timeout=30.0) as client:
        response = await client.post(GOOGLE_TOKEN, data={
            "client_id": client_id, "client_secret": client_secret,
            "refresh_token": refresh_token, "grant_type": "refresh_token",
        })
    if response.status_code >= 400:
        raise RuntimeError("YouTube access token refresh failed. Reconnect the channel in FRIDAY.")
    data = response.json()
    access_token = data.get("access_token")
    if not access_token:
        raise RuntimeError("Google did not return an access token.")
    new_refresh = data.get("refresh_token")
    if new_refresh:
        encrypted = _fernet().encrypt(str(new_refresh).encode()).decode()
        with get_engine().begin() as conn:
            conn.execute(update(youtube_connections).where(
                youtube_connections.c.owner_id == owner_id
            ).values(refresh_token_encrypted=encrypted, updated_at=utcnow()))
    return str(access_token)


def _video_metadata(job: dict, visibility: str) -> dict:
    result = job.get("result_json") or job.get("result") or {}
    request = job.get("request_json") or job.get("request") or {}
    if visibility not in {"private", "unlisted", "public"}:
        raise RuntimeError("Invalid YouTube visibility; upload is blocked.")
    title = str(result.get("title") or "").strip()
    description = str(result.get("description") or "").strip()
    tags = result.get("tags") if isinstance(result.get("tags"), list) else []
    if not title or len(title) > 100 or not description:
        raise RuntimeError("Video title/description metadata is incomplete; upload is blocked.")
    description = (description + f"\n\nFRIDAY_JOB_ID: {job['id']}")[:5000]
    is_kids_content = (
        str(request.get("market") or "").lower() == "kids"
        or str(request.get("audience") or "").lower() in {"kids", "children"}
    )
    status = {
        "privacyStatus": visibility,
        "selfDeclaredMadeForKids": is_kids_content,
    }
    snippet = {
        "title": title,
        "description": description,
        "tags": [str(tag)[:40] for tag in tags[:15]],
        "categoryId": "27" if is_kids_content or str(request.get("audience") or "").lower() == "education" else "22",
    }
    return {"snippet": snippet, "status": status}


async def _start_session(client: httpx.AsyncClient, token: str, video_path: Path,
                         metadata: dict) -> str:
    total = video_path.stat().st_size
    response = await client.post(
        YOUTUBE_UPLOAD,
        params={"uploadType": "resumable", "part": "snippet,status"},
        json=metadata,
        headers={
            "Authorization": "Bearer " + token,
            "Content-Type": "application/json; charset=UTF-8",
            "X-Upload-Content-Length": str(total),
            "X-Upload-Content-Type": "video/mp4",
        },
    )
    if response.status_code not in {200, 201}:
        raise RuntimeError(f"YouTube resumable upload session could not start (HTTP {response.status_code}).")
    location = response.headers.get("Location")
    if not location or not location.startswith("https://"):
        raise RuntimeError("Google did not return a valid resumable upload session URL.")
    return location


async def _query_upload_session(client: httpx.AsyncClient, token: str,
                               session_uri: str, total: int) -> tuple[str, int, dict | None]:
    """Ask Google for the authoritative upload offset or completed video receipt."""
    last_error = None
    for attempt in range(4):
        try:
            response = await client.put(
                session_uri,
                content=b"",
                headers={
                    "Authorization": "Bearer " + token,
                    "Content-Length": "0",
                    "Content-Range": f"bytes */{total}",
                },
            )
            if response.status_code in {200, 201}:
                data = response.json()
                if not data.get("id"):
                    raise RuntimeError("Completed YouTube upload status did not include a video ID.")
                return "complete", total, data
            if response.status_code == 308:
                header = response.headers.get("Range", "")
                if not header:
                    return "active", 0, None
                if not header.startswith("bytes=0-"):
                    raise RuntimeError("Google returned an invalid resumable upload Range header.")
                uploaded_through = int(header.split("-", 1)[1])
                offset = uploaded_through + 1
                if offset > total:
                    raise RuntimeError("Google upload offset exceeds the local video size.")
                return "active", offset, None
            if response.status_code in {404, 410}:
                return "expired", 0, None
            if response.status_code not in {408, 429, 500, 502, 503, 504}:
                raise RuntimeError(f"YouTube upload-session status check failed (HTTP {response.status_code}).")
            last_error = RuntimeError(f"Transient YouTube session status response {response.status_code}.")
        except httpx.HTTPError as exc:
            last_error = exc
        if attempt < 3:
            await asyncio.sleep(min(20, 2 ** attempt))
    raise RuntimeError("Could not verify resumable YouTube upload session: " + str(last_error)[:400])


async def _upload_chunks(client: httpx.AsyncClient, token: str, video_path: Path,
                         session_uri: str, offset: int, set_stage, heartbeat) -> dict:
    total = video_path.stat().st_size
    if offset < 0 or offset > total:
        raise RuntimeError("Saved YouTube upload offset is invalid.")
    with video_path.open("rb") as handle:
        handle.seek(offset)
        while offset < total:
            heartbeat()
            chunk = handle.read(min(CHUNK_SIZE, total - offset))
            if not chunk:
                raise RuntimeError("Could not read the next video upload chunk.")
            end = offset + len(chunk) - 1
            last_error = None
            response = None
            for attempt in range(4):
                try:
                    response = await client.put(
                        session_uri,
                        content=chunk,
                        headers={
                            "Authorization": "Bearer " + token,
                            "Content-Type": "video/mp4",
                            "Content-Length": str(len(chunk)),
                            "Content-Range": f"bytes {offset}-{end}/{total}",
                        },
                    )
                    if response.status_code in {200, 201, 308}:
                        break
                    if response.status_code not in {408, 429, 500, 502, 503, 504}:
                        raise RuntimeError(f"YouTube video chunk rejected (HTTP {response.status_code}).")
                    last_error = RuntimeError(f"Transient YouTube upload response {response.status_code}.")
                except (httpx.HTTPError, RuntimeError) as exc:
                    last_error = exc
                await asyncio.sleep(min(20, 2 ** attempt))
                heartbeat()
            if response is None or response.status_code not in {200, 201, 308}:
                raise RuntimeError(str(last_error or "YouTube chunk upload failed.")[:500])
            if response.status_code in {200, 201}:
                data = response.json()
                if not data.get("id"):
                    raise RuntimeError("YouTube upload response did not include a video ID.")
                return data
            range_header = response.headers.get("Range", "")
            if range_header.startswith("bytes=0-"):
                offset = int(range_header.split("-", 1)[1]) + 1
            else:
                offset = end + 1
            set_stage("uploading", {"youtube_upload": {
                "session_uri": session_uri, "offset": offset, "total": total,
            }})
            handle.seek(offset)
    raise RuntimeError("YouTube upload ended without a completion response.")


async def upload_job_video(job: dict, owner_id: str, visibility: str,
                           set_stage, heartbeat) -> dict:
    result = job.get("result_json") or job.get("result") or {}
    artifacts = result.get("artifacts") or {}
    video_key = artifacts.get("video")
    if not video_key:
        raise RuntimeError("Finished video artifact is missing. Upload was not attempted.")
    token = await _access_token(owner_id)
    prior = result.get("youtube_upload") or {}
    with tempfile.TemporaryDirectory(prefix="friday-youtube-") as temp_dir:
        video_path = download_file(video_key, Path(temp_dir) / "upload.mp4")
        if video_path.stat().st_size > 256 * 1024 * 1024:
            raise RuntimeError("YouTube upload blocked: video exceeds the configured 256 MB ceiling.")
        metadata = _video_metadata(job, visibility)
        async with httpx.AsyncClient(timeout=httpx.Timeout(180.0, connect=30.0)) as client:
            session_uri = prior.get("session_uri")
            offset = 0
            response = None
            total = video_path.stat().st_size
            if session_uri:
                # The saved client offset can lag behind the provider; trust Google's status.
                state, offset, response = await _query_upload_session(
                    client, token, session_uri, total
                )
                if state == "expired":
                    session_uri = None
                elif state == "active":
                    set_stage("uploading", {"youtube_upload": {
                        "session_uri": session_uri, "offset": offset, "total": total,
                    }})
            if not session_uri:
                session_uri = await _start_session(client, token, video_path, metadata)
                offset = 0
                set_stage("uploading", {"youtube_upload": {
                    "session_uri": session_uri, "offset": 0, "total": total,
                }})
            if response is None:
                response = await _upload_chunks(client, token, video_path, session_uri,
                                                offset, set_stage, heartbeat)
            video_id = str(response["id"])
            thumbnail_state = "not_configured"
            thumbnail_key = artifacts.get("thumbnail")
            if thumbnail_key:
                try:
                    thumb = download_file(thumbnail_key, Path(temp_dir) / "thumbnail.jpg")
                    thumb_response = await client.post(
                        YOUTUBE_THUMBNAIL, params={"videoId": video_id},
                        content=thumb.read_bytes(),
                        headers={"Authorization": "Bearer " + token, "Content-Type": "image/jpeg"},
                    )
                    if thumb_response.status_code in {200, 201}:
                        thumbnail_state = "uploaded"
                    else:
                        thumbnail_state = f"failed_http_{thumb_response.status_code}"
                except Exception as exc:
                    thumbnail_state = "failed_" + type(exc).__name__
        return {
            "video_id": video_id,
            "video_url": "https://www.youtube.com/watch?v=" + video_id,
            "visibility": visibility,
            "thumbnail_status": thumbnail_state,
        }
