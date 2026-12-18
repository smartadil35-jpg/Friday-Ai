"""YouTube OAuth 2.0 connection foundation.

Only the youtube.upload scope is requested. Refresh tokens are encrypted at rest;
they are never returned to the browser or written to application logs.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import secrets
import time
from datetime import datetime, timezone
from urllib.parse import urlencode

import httpx
from cryptography.fernet import Fernet, InvalidToken
from fastapi import APIRouter, Header, HTTPException, Request
from sqlalchemy import insert, select, update
from sqlalchemy.exc import SQLAlchemyError

from .auth import verify_session
from .database import get_engine, initialize_database, is_durable_database, require_durable_database, utcnow, youtube_connections

router = APIRouter(prefix="/youtube", tags=["YouTube"])
YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"
GOOGLE_AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
GOOGLE_TOKEN = "https://oauth2.googleapis.com/token"
GOOGLE_CHANNEL = "https://www.googleapis.com/youtube/v3/channels"


def _owner(authorization: str | None) -> str:
    token = authorization[7:].strip() if authorization and authorization.lower().startswith("bearer ") else ""
    if not verify_session(token):
        raise HTTPException(status_code=401, detail="Login required or session expired.")
    return os.getenv("FRIDAY_LOGIN_USERNAME", "").strip()


def _oauth_config() -> tuple[str, str, str]:
    client_id = os.getenv("YOUTUBE_CLIENT_ID", "").strip()
    client_secret = os.getenv("YOUTUBE_CLIENT_SECRET", "").strip()
    redirect_uri = os.getenv("YOUTUBE_REDIRECT_URI", "").strip()
    if not (client_id and client_secret and redirect_uri):
        raise HTTPException(status_code=503, detail="YouTube OAuth is not configured. Set YOUTUBE_CLIENT_ID, YOUTUBE_CLIENT_SECRET and YOUTUBE_REDIRECT_URI in the backend environment.")
    return client_id, client_secret, redirect_uri


def _fernet() -> Fernet:
    key = os.getenv("FRIDAY_TOKEN_ENCRYPTION_KEY", "").strip()
    if not key:
        raise HTTPException(status_code=503, detail="YouTube token encryption is not configured. Set FRIDAY_TOKEN_ENCRYPTION_KEY (Fernet key) in the backend environment.")
    try:
        return Fernet(key.encode())
    except Exception as exc:
        raise HTTPException(status_code=503, detail="FRIDAY_TOKEN_ENCRYPTION_KEY is invalid; provide a valid Fernet key.") from exc


def _sign_state(payload: dict) -> str:
    secret = os.getenv("FRIDAY_AUTH_SECRET", "").encode()
    encoded = base64.urlsafe_b64encode(json.dumps(payload, separators=(",", ":")).encode()).decode().rstrip("=")
    signature = hmac.new(secret, encoded.encode(), hashlib.sha256).digest()
    return encoded + "." + base64.urlsafe_b64encode(signature).decode().rstrip("=")


def _read_state(state: str) -> dict:
    try:
        encoded, supplied = state.split(".", 1)
        secret = os.getenv("FRIDAY_AUTH_SECRET", "").encode()
        expected = hmac.new(secret, encoded.encode(), hashlib.sha256).digest()
        supplied_bytes = base64.urlsafe_b64decode(supplied + "=" * (-len(supplied) % 4))
        if not hmac.compare_digest(expected, supplied_bytes):
            raise ValueError("signature")
        payload = json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))
        if (int(time.time()) - int(payload["iat"]) > 600
                or int(payload["iat"]) > int(time.time()) + 60
                or payload.get("purpose") != "youtube_oauth"
                or not payload.get("nonce")
                or not payload.get("owner")):
            raise ValueError("expired")
        return payload
    except Exception as exc:
        raise HTTPException(status_code=400, detail="YouTube OAuth state is invalid or expired. Start connection again.") from exc


@router.get("/connection")
async def youtube_connection(authorization: str | None = Header(default=None)):
    owner = _owner(authorization)
    if not is_durable_database():
        return {"connected": False, "configured": False, "durable_storage": False,
                "message": "Configure PostgreSQL before connecting YouTube."}
    initialize_database()
    with get_engine().connect() as conn:
        row = conn.execute(select(youtube_connections).where(youtube_connections.c.owner_id == owner)).mappings().first()
    if not row:
        return {"connected": False, "configured": all(os.getenv(k) for k in ("YOUTUBE_CLIENT_ID", "YOUTUBE_CLIENT_SECRET", "YOUTUBE_REDIRECT_URI", "FRIDAY_TOKEN_ENCRYPTION_KEY")), "durable_storage": True}
    return {"connected": True, "channel_id": row["channel_id"], "channel_title": row["channel_title"],
            "connected_at": row["connected_at"].isoformat(), "durable_storage": True}


@router.get("/connect")
async def youtube_connect(authorization: str | None = Header(default=None)):
    owner = _owner(authorization)
    require_durable_database()
    client_id, _, redirect_uri = _oauth_config()
    _fernet()
    state = _sign_state({"owner": owner, "iat": int(time.time()), "nonce": secrets.token_urlsafe(18), "purpose": "youtube_oauth"})
    query = urlencode({
        "client_id": client_id, "redirect_uri": redirect_uri,
        "response_type": "code", "scope": YOUTUBE_SCOPE,
        "access_type": "offline", "prompt": "consent", "include_granted_scopes": "true",
        "state": state,
    })
    return {"authorization_url": GOOGLE_AUTH + "?" + query, "expires_in_seconds": 600,
            "message": "Open this URL and authorize the intended YouTube channel."}


@router.get("/oauth/callback")
async def youtube_oauth_callback(state: str, code: str | None = None, error: str | None = None):
    if error:
        raise HTTPException(status_code=400, detail="Google authorization was cancelled or denied.")
    if not code:
        raise HTTPException(status_code=400, detail="Google did not return an authorization code.")
    payload = _read_state(state)
    owner = str(payload.get("owner", ""))
    if not owner:
        raise HTTPException(status_code=400, detail="OAuth state did not contain an owner.")
    require_durable_database()
    client_id, client_secret, redirect_uri = _oauth_config()
    cipher = _fernet()
    async with httpx.AsyncClient(timeout=25.0) as client:
        token_response = await client.post(GOOGLE_TOKEN, data={
            "code": code, "client_id": client_id, "client_secret": client_secret,
            "redirect_uri": redirect_uri, "grant_type": "authorization_code",
        })
        if token_response.status_code >= 400:
            raise HTTPException(status_code=502, detail="Google token exchange failed. Check OAuth client and redirect URI.")
        tokens = token_response.json()
        access_token = tokens.get("access_token")
        refresh_token = tokens.get("refresh_token")
        if not access_token or not refresh_token:
            raise HTTPException(status_code=502, detail="Google did not return an offline refresh token. Revoke FRIDAY access in Google Account permissions and reconnect.")
        channel_response = await client.get(GOOGLE_CHANNEL, params={"part": "snippet", "mine": "true"},
            headers={"Authorization": "Bearer " + access_token})
        if channel_response.status_code >= 400:
            raise HTTPException(status_code=502, detail="Could not verify the authorized YouTube channel.")
        items = channel_response.json().get("items", [])
        if not items:
            raise HTTPException(status_code=502, detail="Google authorization succeeded but no YouTube channel was found.")
        channel = items[0]
    now = utcnow()
    row = {
        "owner_id": owner, "channel_id": channel["id"],
        "channel_title": channel.get("snippet", {}).get("title", "YouTube channel"),
        "refresh_token_encrypted": cipher.encrypt(refresh_token.encode()).decode(),
        "scope": tokens.get("scope", YOUTUBE_SCOPE),
        "connected_at": now, "updated_at": now,
    }
    initialize_database()
    with get_engine().begin() as conn:
        existing = conn.execute(select(youtube_connections.c.owner_id).where(youtube_connections.c.owner_id == owner)).first()
        if existing:
            conn.execute(update(youtube_connections).where(youtube_connections.c.owner_id == owner).values(**row))
        else:
            conn.execute(insert(youtube_connections).values(**row))
    return {"connected": True, "channel_id": row["channel_id"], "channel_title": row["channel_title"],
            "message": "YouTube channel connected. Refresh token is encrypted and stored server-side."}


@router.post("/disconnect")
async def disconnect_youtube(authorization: str | None = Header(default=None)):
    owner = _owner(authorization)
    require_durable_database()
    initialize_database()
    with get_engine().begin() as conn:
        result = conn.execute(youtube_connections.delete().where(youtube_connections.c.owner_id == owner))
    return {"disconnected": result.rowcount > 0}
