"""Secure YouTube channel controller for FRIDAY.

The refresh token is encrypted at rest. Configure a persistent token DB path on
the host (for example /var/data/friday_youtube.sqlite3 on a mounted disk).
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import sqlite3
import time
from datetime import date, timedelta
from typing import Any
from urllib.parse import urlencode

import httpx
from cryptography.fernet import Fernet, InvalidToken
from fastapi import APIRouter, File, Form, HTTPException, UploadFile
from fastapi.responses import HTMLResponse
from pydantic import BaseModel, Field

from .auth import auth_configured

router = APIRouter(prefix="/youtube", tags=["YouTube Controller"])

GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
YT_API = "https://www.googleapis.com/youtube/v3"
YT_UPLOAD_API = "https://www.googleapis.com/upload/youtube/v3"
YT_ANALYTICS_API = "https://youtubeanalytics.googleapis.com/v2/reports"
YT_SCOPES = (
    "https://www.googleapis.com/auth/youtube",
    "https://www.googleapis.com/auth/yt-analytics.readonly",
)
_CHUNK_SIZE = 8 * 1024 * 1024  # YouTube resumable chunks must be 256 KiB multiples.
_access_cache: dict[str, Any] = {"token": None, "expires_at": 0}


def _config() -> tuple[str, str, str]:
    client_id = os.getenv("YOUTUBE_CLIENT_ID", "").strip()
    client_secret = os.getenv("YOUTUBE_CLIENT_SECRET", "").strip()
    redirect_uri = os.getenv("YOUTUBE_REDIRECT_URI", "").strip()
    if not all((client_id, client_secret, redirect_uri)):
        raise HTTPException(
            status_code=503,
            detail="YouTube OAuth is not configured. Add YOUTUBE_CLIENT_ID, YOUTUBE_CLIENT_SECRET and YOUTUBE_REDIRECT_URI to FRIDAY's server environment.",
        )
    if not redirect_uri.startswith("https://"):
        raise HTTPException(status_code=503, detail="YOUTUBE_REDIRECT_URI must be an HTTPS callback URL.")
    return client_id, client_secret, redirect_uri


def _fernet() -> Fernet:
    key = os.getenv("FRIDAY_YOUTUBE_TOKEN_ENCRYPTION_KEY", "").strip().encode()
    if not key:
        raise HTTPException(status_code=503, detail="YouTube token encryption key is not configured on the server.")
    try:
        return Fernet(key)
    except (ValueError, TypeError) as exc:
        raise HTTPException(status_code=503, detail="FRIDAY_YOUTUBE_TOKEN_ENCRYPTION_KEY must be a valid Fernet key.") from exc


def _db_path() -> str:
    # Mount a persistent volume at /var/data on the hosting service.
    path = os.getenv("FRIDAY_YOUTUBE_TOKEN_DB_PATH", "/var/data/friday_youtube.sqlite3")
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    return path


def _db() -> sqlite3.Connection:
    conn = sqlite3.connect(_db_path(), timeout=15)
    conn.execute(
        "CREATE TABLE IF NOT EXISTS youtube_oauth (id INTEGER PRIMARY KEY CHECK(id=1), refresh_token BLOB NOT NULL, connected_at INTEGER NOT NULL)"
    )
    conn.commit()
    return conn


def _save_refresh_token(refresh_token: str) -> None:
    encrypted = _fernet().encrypt(refresh_token.encode("utf-8"))
    with _db() as conn:
        conn.execute(
            "INSERT INTO youtube_oauth(id, refresh_token, connected_at) VALUES(1, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET refresh_token=excluded.refresh_token, connected_at=excluded.connected_at",
            (encrypted, int(time.time())),
        )


def _load_refresh_token() -> str | None:
    try:
        with _db() as conn:
            row = conn.execute("SELECT refresh_token FROM youtube_oauth WHERE id=1").fetchone()
        if not row:
            return None
        return _fernet().decrypt(row[0]).decode("utf-8")
    except InvalidToken as exc:
        raise HTTPException(status_code=500, detail="Saved YouTube authorization could not be decrypted. Reconnect YouTube after checking the server encryption key.") from exc


def _clear_refresh_token() -> None:
    with _db() as conn:
        conn.execute("DELETE FROM youtube_oauth WHERE id=1")
    _access_cache.update(token=None, expires_at=0)


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def _unb64(data: str) -> bytes:
    return base64.urlsafe_b64decode(data + "=" * (-len(data) % 4))


def _new_state() -> str:
    if not auth_configured():
        raise HTTPException(status_code=503, detail="Configure FRIDAY's single owner login before connecting YouTube.")
    secret = os.environ["FRIDAY_AUTH_SECRET"].encode()
    user = os.environ["FRIDAY_LOGIN_USERNAME"]
    payload = json.dumps({"u": user, "exp": int(time.time()) + 600, "n": _b64(os.urandom(18))}, separators=(",", ":")).encode()
    body = _b64(payload)
    signature = hmac.new(secret, body.encode(), hashlib.sha256).digest()
    return body + "." + _b64(signature)


def _valid_state(state: str) -> bool:
    try:
        body, supplied = state.split(".", 1)
        if not auth_configured():
            return False
        secret = os.environ["FRIDAY_AUTH_SECRET"].encode()
        expected = hmac.new(secret, body.encode(), hashlib.sha256).digest()
        if not hmac.compare_digest(expected, _unb64(supplied)):
            return False
        data = json.loads(_unb64(body))
        return (
            data.get("u") == os.environ["FRIDAY_LOGIN_USERNAME"]
            and isinstance(data.get("exp"), int)
            and int(time.time()) <= data["exp"]
        )
    except (ValueError, TypeError, KeyError, json.JSONDecodeError):
        return False


async def _google_json(method: str, url: str, access_token: str, **kwargs: Any) -> dict:
    headers = dict(kwargs.pop("headers", {}) or {})
    headers["Authorization"] = f"Bearer {access_token}"
    try:
        async with httpx.AsyncClient(timeout=60) as client:
            response = await client.request(method, url, headers=headers, **kwargs)
        if response.status_code >= 400:
            detail = ""
            try:
                detail = response.json().get("error", {}).get("message", "")
            except (ValueError, AttributeError):
                detail = response.text
            if response.status_code == 401:
                _access_cache.update(token=None, expires_at=0)
            raise HTTPException(
                status_code=502,
                detail=f"YouTube API returned HTTP {response.status_code}: {str(detail)[:400]}",
            )
        if not response.content:
            return {}
        return response.json()
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Could not reach YouTube. Check the server network and try again.") from exc


async def _access_token() -> str:
    refresh_token = _load_refresh_token()
    if not refresh_token:
        raise HTTPException(status_code=409, detail="YouTube is not connected. Connect the channel first.")
    if _access_cache["token"] and _access_cache["expires_at"] > time.time() + 90:
        return str(_access_cache["token"])
    client_id, client_secret, _ = _config()
    try:
        async with httpx.AsyncClient(timeout=30) as client:
            response = await client.post(GOOGLE_TOKEN_URL, data={
                "client_id": client_id,
                "client_secret": client_secret,
                "refresh_token": refresh_token,
                "grant_type": "refresh_token",
            })
        data = response.json()
        if response.status_code >= 400 or not data.get("access_token"):
            raise HTTPException(status_code=401, detail="YouTube authorization expired or was revoked. Reconnect the channel.")
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Google OAuth token refresh failed.") from exc
    _access_cache.update(token=data["access_token"], expires_at=time.time() + int(data.get("expires_in", 3600)))
    return str(data["access_token"])


@router.get("/status")
async def youtube_status():
    configured = all(os.getenv(k) for k in ("YOUTUBE_CLIENT_ID", "YOUTUBE_CLIENT_SECRET", "YOUTUBE_REDIRECT_URI", "FRIDAY_YOUTUBE_TOKEN_ENCRYPTION_KEY"))
    try:
        connected = bool(_load_refresh_token()) if configured else False
    except HTTPException:
        connected = False
    return {"configured": configured, "connected": connected, "controller": "YouTube Data API v3"}


@router.get("/oauth/start")
async def youtube_oauth_start():
    client_id, _, redirect_uri = _config()
    _fernet()
    state = _new_state()
    params = {
        "client_id": client_id,
        "redirect_uri": redirect_uri,
        "response_type": "code",
        "scope": " ".join(YT_SCOPES),
        "access_type": "offline",
        "prompt": "consent",
        "include_granted_scopes": "true",
        "state": state,
    }
    return {"authorization_url": GOOGLE_AUTH_URL + "?" + urlencode(params), "expires_in_seconds": 600}


@router.get("/oauth/callback", response_class=HTMLResponse)
async def youtube_oauth_callback(code: str | None = None, state: str | None = None, error: str | None = None):
    if error:
        return HTMLResponse("<h2>FRIDAY YouTube connection was not approved.</h2>You can return to FRIDAY and try again.", status_code=400)
    if not code or not state or not _valid_state(state):
        raise HTTPException(status_code=400, detail="Invalid or expired YouTube OAuth state. Start the connection again from FRIDAY.")
    client_id, client_secret, redirect_uri = _config()
    try:
        async with httpx.AsyncClient(timeout=30) as client:
            response = await client.post(GOOGLE_TOKEN_URL, data={
                "code": code,
                "client_id": client_id,
                "client_secret": client_secret,
                "redirect_uri": redirect_uri,
                "grant_type": "authorization_code",
            })
        data = response.json()
        if response.status_code >= 400 or not data.get("access_token"):
            raise HTTPException(status_code=502, detail="Google could not complete YouTube authorization. Check OAuth client and redirect URI.")
        refresh_token = data.get("refresh_token") or _load_refresh_token()
        if not refresh_token:
            raise HTTPException(status_code=502, detail="Google did not return a refresh token. Revoke the old FRIDAY grant and reconnect with consent.")
        _save_refresh_token(refresh_token)
        _access_cache.update(token=data["access_token"], expires_at=time.time() + int(data.get("expires_in", 3600)))
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Google OAuth exchange failed.") from exc
    return HTMLResponse("<h2>FRIDAY is connected to your YouTube channel.</h2><p>You can close this page and return to FRIDAY.</p>")


@router.get("/channel")
async def youtube_channel():
    token = await _access_token()
    data = await _google_json("GET", f"{YT_API}/channels", token, params={
        "part": "id,snippet,brandingSettings,statistics,contentDetails,status", "mine": "true"
    })
    items = data.get("items") or []
    if not items:
        raise HTTPException(status_code=404, detail="No YouTube channel was found for the authorized Google account.")
    channel = items[0]
    return {
        "id": channel.get("id"),
        "title": (channel.get("snippet") or {}).get("title"),
        "description": (channel.get("brandingSettings") or {}).get("channel", {}).get("description"),
        "keywords": (channel.get("brandingSettings") or {}).get("channel", {}).get("keywords"),
        "custom_url": (channel.get("snippet") or {}).get("customUrl"),
        "statistics": channel.get("statistics"),
        "uploads_playlist_id": (channel.get("contentDetails") or {}).get("relatedPlaylists", {}).get("uploads"),
        "banner": (channel.get("brandingSettings") or {}).get("image", {}).get("bannerExternalUrl"),
        "note": "The API does not write the channel title or profile image; use YouTube Studio for those two fields.",
    }


@router.post("/channel/banner")
async def update_channel_banner(file: UploadFile = File(...)):
    """Upload and apply a channel banner using YouTube's documented two-call flow."""
    token = await _access_token()
    if file.content_type not in ("image/jpeg", "image/png"):
        raise HTTPException(status_code=415, detail="Channel banner must be JPEG or PNG.")
    raw = await file.read(6 * 1024 * 1024 + 1)
    if len(raw) > 6 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="YouTube channel banner must be 6 MB or smaller.")
    try:
        async with httpx.AsyncClient(timeout=90) as client:
            upload = await client.post(
                f"{YT_UPLOAD_API}/channelBanners/insert",
                params={"uploadType": "media"},
                headers={"Authorization": f"Bearer {token}", "Content-Type": file.content_type},
                content=raw,
            )
        if upload.status_code >= 400:
            detail = upload.json().get("error", {}).get("message", upload.text[:300])
            raise HTTPException(status_code=502, detail=f"YouTube banner upload failed: {detail}")
        banner_url = upload.json().get("url")
        if not banner_url:
            raise HTTPException(status_code=502, detail="YouTube banner upload returned no URL.")
        channel_data = await _google_json(
            "GET", f"{YT_API}/channels", token,
            params={"part": "id", "mine": "true"},
        )
        channels = channel_data.get("items") or []
        if not channels:
            raise HTTPException(status_code=404, detail="No authorized YouTube channel found.")
        updated = await _google_json(
            "PUT", f"{YT_API}/channels", token,
            params={"part": "brandingSettings"},
            json={"id": channels[0]["id"], "brandingSettings": {"image": {"bannerExternalUrl": banner_url}}},
        )
        return {"status": "submitted", "banner_url": banner_url, "channel_update": updated}
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Channel banner update failed. Check the channel in YouTube Studio before retrying.") from exc


class BrandingUpdate(BaseModel):
    description: str | None = Field(default=None, max_length=1000)
    keywords: str | None = Field(default=None, max_length=500)
    country: str | None = Field(default=None, min_length=2, max_length=2)
    default_language: str | None = Field(default=None, max_length=20)


@router.post("/channel/branding")
@router.patch("/channel/branding")
async def update_channel_branding(request: BrandingUpdate):
    token = await _access_token()
    current = await _google_json("GET", f"{YT_API}/channels", token, params={"part": "brandingSettings", "mine": "true"})
    items = current.get("items") or []
    if not items:
        raise HTTPException(status_code=404, detail="No channel found.")
    channel = items[0]
    existing = (channel.get("brandingSettings") or {}).get("channel") or {}
    writable = ("country", "defaultLanguage", "description", "keywords",
                "trackingAnalyticsAccountId", "unsubscribedTrailer")
    channel_settings = {key: existing[key] for key in writable if key in existing}
    if request.description is not None:
        channel_settings["description"] = request.description
    if request.keywords is not None:
        channel_settings["keywords"] = request.keywords
    if request.country is not None:
        channel_settings["country"] = request.country.upper()
    if request.default_language is not None:
        channel_settings["defaultLanguage"] = request.default_language
    body = {"id": channel["id"], "brandingSettings": {"channel": channel_settings}}
    return await _google_json("PUT", f"{YT_API}/channels", token, params={"part": "brandingSettings"}, json=body)


@router.get("/categories")
async def list_video_categories(region_code: str = "IN"):
    token = await _access_token()
    data = await _google_json("GET", f"{YT_API}/videoCategories", token, params={"part": "snippet", "regionCode": region_code.upper()})
    return {"categories": [
        {"id": item.get("id"), "title": (item.get("snippet") or {}).get("title")}
        for item in data.get("items", []) if (item.get("snippet") or {}).get("assignable")
    ]}


class VideoMetadata(BaseModel):
    title: str = Field(min_length=1, max_length=100)
    description: str = Field(default="", max_length=5000)
    tags: list[str] = Field(default_factory=list, max_length=30)
    category_id: str = Field(default="27", min_length=1, max_length=8)
    language: str = Field(default="hi", max_length=20)
    privacy_status: str = Field(default="private", pattern="^(private|unlisted|public)$")
    made_for_kids: bool | None = None
    contains_synthetic_media: bool | None = None


def _video_body(metadata: VideoMetadata) -> dict:
    snippet: dict[str, Any] = {
        "title": metadata.title,
        "description": metadata.description,
        "tags": metadata.tags,
        "categoryId": metadata.category_id,
        "defaultLanguage": metadata.language,
    }
    status: dict[str, Any] = {"privacyStatus": metadata.privacy_status}
    if metadata.made_for_kids is not None:
        status["selfDeclaredMadeForKids"] = metadata.made_for_kids
    if metadata.contains_synthetic_media is not None:
        status["containsSyntheticMedia"] = metadata.contains_synthetic_media
    return {"snippet": snippet, "status": status}


@router.post("/videos/upload")
async def upload_video(
    file: UploadFile = File(...),
    metadata_json: str = Form(...),
    confirm_publication: bool = Form(default=False),
):
    token = await _access_token()
    try:
        metadata = VideoMetadata.model_validate_json(metadata_json)
    except Exception as exc:
        raise HTTPException(status_code=400, detail="metadata_json must contain valid video title, description, tags and category settings.") from exc
    if metadata.privacy_status == "public" and not confirm_publication:
        raise HTTPException(status_code=400, detail="Public upload requires confirm_publication=true. Use private or unlisted for drafts.")
    if file.content_type not in ("video/mp4", "video/quicktime", "video/webm", "video/x-matroska", "application/octet-stream"):
        raise HTTPException(status_code=415, detail="Unsupported video file type.")
    total = file.size
    if not total or total > 20 * 1024 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="Video must be between 1 byte and 20 GB for this FRIDAY upload route.")
    # Start one resumable session. Video bytes are streamed in 8 MiB chunks
    # so FRIDAY does not load the whole video into RAM.
    try:
        async with httpx.AsyncClient(timeout=60) as client:
            init = await client.post(
                f"{YT_UPLOAD_API}/videos",
                params={"uploadType": "resumable", "part": "snippet,status"},
                headers={
                    "Authorization": f"Bearer {token}",
                    "Content-Type": "application/json; charset=UTF-8",
                    "X-Upload-Content-Type": file.content_type or "application/octet-stream",
                    "X-Upload-Content-Length": str(total),
                },
                json=_video_body(metadata),
            )
        if init.status_code >= 400 or not init.headers.get("Location"):
            raise HTTPException(status_code=502, detail="YouTube did not create a resumable upload session.")
        upload_url = init.headers["Location"]
        offset = 0
        no_ack_retries = 0
        result: dict[str, Any] | None = None
        async with httpx.AsyncClient(timeout=httpx.Timeout(connect=30, read=600, write=600, pool=30)) as client:
            while offset < total:
                await file.seek(offset)
                chunk = await file.read(min(_CHUNK_SIZE, total - offset))
                if not chunk:
                    raise HTTPException(status_code=502, detail="Video upload stream ended before the full file was sent.")
                end = offset + len(chunk) - 1
                response = await client.put(upload_url, content=chunk, headers={
                    "Content-Type": file.content_type or "application/octet-stream",
                    "Content-Length": str(len(chunk)),
                    "Content-Range": f"bytes {offset}-{end}/{total}",
                })
                if response.status_code in (200, 201):
                    result = response.json()
                    offset = end + 1
                    break
                if response.status_code != 308:
                    detail = ""
                    try:
                        detail = response.json().get("error", {}).get("message", "")
                    except (ValueError, AttributeError):
                        detail = response.text
                    raise HTTPException(status_code=502, detail=f"YouTube upload failed (HTTP {response.status_code}): {str(detail)[:300]}")
                acknowledged = response.headers.get("Range")
                if not acknowledged:
                    no_ack_retries += 1
                    if no_ack_retries > 3:
                        raise HTTPException(status_code=502, detail="YouTube did not acknowledge uploaded chunks; stop and check the upload before retrying.")
                    continue
                try:
                    next_offset = int(acknowledged.rsplit("-", 1)[-1]) + 1
                except ValueError as exc:
                    raise HTTPException(status_code=502, detail="YouTube returned an invalid resumable upload offset.") from exc
                if next_offset <= offset or next_offset > end + 1:
                    raise HTTPException(status_code=502, detail="YouTube returned an unexpected resumable upload offset.")
                offset = next_offset
                no_ack_retries = 0
        if not result or not result.get("id"):
            raise HTTPException(status_code=502, detail="YouTube upload did not return a video ID.")
        return {"status": "uploaded", "video_id": result["id"], "privacy_status": metadata.privacy_status,
                "url": f"https://www.youtube.com/watch?v={result['id']}"}
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Video upload connection failed. Check upload status before retrying to avoid duplicates.") from exc


class VideoPatch(BaseModel):
    title: str | None = Field(default=None, max_length=100)
    description: str | None = Field(default=None, max_length=5000)
    tags: list[str] | None = Field(default=None, max_length=30)
    category_id: str | None = Field(default=None, max_length=8)


@router.patch("/videos/{video_id}/metadata")
async def update_video_metadata(video_id: str, request: VideoPatch):
    token = await _access_token()
    current = await _google_json("GET", f"{YT_API}/videos", token, params={"part": "snippet", "id": video_id})
    items = current.get("items") or []
    if not items:
        raise HTTPException(status_code=404, detail="Video not found or not owned by this channel.")
    old = items[0].get("snippet") or {}
    snippet = {k: old[k] for k in ("title", "description", "tags", "categoryId", "defaultLanguage", "defaultAudioLanguage") if k in old}
    changes = request.model_dump(exclude_none=True)
    mapping = {"category_id": "categoryId"}
    for key, value in changes.items():
        snippet[mapping.get(key, key)] = value
    return await _google_json("PUT", f"{YT_API}/videos", token, params={"part": "snippet"}, json={"id": video_id, "snippet": snippet})


@router.post("/videos/{video_id}/visibility")
async def set_video_visibility(
    video_id: str,
    privacy_status: str = Form(...),
    confirm_publication: bool = Form(default=False),
):
    if privacy_status not in ("private", "unlisted", "public"):
        raise HTTPException(status_code=400, detail="Visibility must be private, unlisted or public.")
    if privacy_status == "public" and not confirm_publication:
        raise HTTPException(status_code=400, detail="Public visibility requires confirm_publication=true.")
    token = await _access_token()
    current = await _google_json("GET", f"{YT_API}/videos", token, params={"part": "status", "id": video_id})
    items = current.get("items") or []
    if not items:
        raise HTTPException(status_code=404, detail="Video not found or not owned by this channel.")
    old = items[0].get("status") or {}
    allowed = ("privacyStatus", "license", "embeddable", "publicStatsViewable", "selfDeclaredMadeForKids", "containsSyntheticMedia")
    status = {key: old[key] for key in allowed if key in old}
    status["privacyStatus"] = privacy_status
    result = await _google_json("PUT", f"{YT_API}/videos", token, params={"part": "status"}, json={"id": video_id, "status": status})
    return {"status": "updated", "video": result}


@router.post("/videos/{video_id}/thumbnail")
async def set_video_thumbnail(video_id: str, file: UploadFile = File(...)):
    token = await _access_token()
    if file.content_type not in ("image/jpeg", "image/png"):
        raise HTTPException(status_code=415, detail="Thumbnail must be JPEG or PNG.")
    raw = await file.read(2 * 1024 * 1024 + 1)
    if len(raw) > 2 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="Thumbnail must be 2 MB or smaller.")
    try:
        async with httpx.AsyncClient(timeout=60) as client:
            response = await client.post(
                f"{YT_UPLOAD_API}/thumbnails/set",
                params={"videoId": video_id},
                headers={"Authorization": f"Bearer {token}", "Content-Type": file.content_type},
                content=raw,
            )
        if response.status_code >= 400:
            detail = response.json().get("error", {}).get("message", response.text[:300])
            raise HTTPException(status_code=502, detail=f"YouTube thumbnail update failed: {detail}")
        return {"status": "updated", "thumbnail": response.json()}
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Thumbnail upload failed.") from exc


@router.get("/analytics/summary")
async def youtube_analytics_summary(days: int = 28):
    if days < 1 or days > 90:
        raise HTTPException(status_code=400, detail="days must be from 1 to 90.")
    token = await _access_token()
    end = date.today() - timedelta(days=1)
    start = end - timedelta(days=days - 1)
    data = await _google_json("GET", YT_ANALYTICS_API, token, params={
        "ids": "channel==MINE",
        "startDate": start.isoformat(),
        "endDate": end.isoformat(),
        "metrics": "views,estimatedMinutesWatched,averageViewDuration,subscribersGained,subscribersLost",
        "dimensions": "day",
        "sort": "day",
    })
    return {"start_date": start.isoformat(), "end_date": end.isoformat(),
            "column_headers": data.get("columnHeaders", []), "rows": data.get("rows", [])}


@router.post("/disconnect")
async def youtube_disconnect():
    _clear_refresh_token()
    return {"connected": False, "message": "FRIDAY's saved YouTube authorization has been removed."}
