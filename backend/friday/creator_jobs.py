"""Authenticated Creator Autopilot job API backed by PostgreSQL."""
from __future__ import annotations

from datetime import timedelta
from uuid import uuid4
from fastapi import APIRouter, Header, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError, SQLAlchemyError

from .auth import verify_session
from .database import (
    creator_jobs, create_job, get_engine, get_job, json_safe_job,
    list_jobs, request_cancel, require_durable_database, utcnow,
)

router = APIRouter(prefix="/creator", tags=["Creator Autopilot"])


def _owner(authorization: str | None) -> str:
    token = authorization[7:].strip() if authorization and authorization.lower().startswith("bearer ") else ""
    if not verify_session(token):
        raise HTTPException(status_code=401, detail="Login required or session expired.")
    import os
    return os.getenv("FRIDAY_LOGIN_USERNAME", "").strip()


class CreatorJobRequest(BaseModel):
    topic: str = Field(min_length=3, max_length=240)
    market: str = Field(default="general", pattern="^(general|gold|nasdaq|kids|gaming)$")
    format: str = Field(default="short", pattern="^(short|long)$")
    duration_seconds: int = Field(default=30, ge=20, le=180)
    language: str = Field(default="Hindi/Hinglish", min_length=2, max_length=40)
    audience: str = Field(default="India", min_length=2, max_length=80)
    auto_upload_after_120_seconds: bool = False
    visibility: str = Field(default="private", pattern="^(private|unlisted|public)$")


@router.post("/jobs", status_code=202)
async def submit_creator_job(
    request: CreatorJobRequest,
    authorization: str | None = Header(default=None),
    idempotency_key: str | None = Header(default=None, alias="Idempotency-Key"),
):
    owner = _owner(authorization)
    require_durable_database()
    if idempotency_key and (len(idempotency_key) > 160 or not idempotency_key.strip()):
        raise HTTPException(status_code=400, detail="Idempotency-Key must be 1–160 characters.")
    now = utcnow()
    job_id = str(uuid4())
    row = {
        "id": job_id, "owner_id": owner, "status": "queued", "stage": "queued",
        "request_json": request.model_dump(), "result_json": {},
        "error": None, "attempts": 0, "cancel_requested": False,
        "idempotency_key": idempotency_key.strip() if idempotency_key else None,
        "created_at": now, "updated_at": now, "started_at": None, "finished_at": None,
    }
    try:
        saved = create_job(row)
    except IntegrityError:
        if idempotency_key:
            with get_engine().connect() as conn:
                existing = conn.execute(select(creator_jobs).where(
                    creator_jobs.c.owner_id == owner,
                    creator_jobs.c.idempotency_key == idempotency_key.strip()
                )).mappings().first()
                if existing:
                    return {"job": json_safe_job(dict(existing)), "deduplicated": True}
        raise HTTPException(status_code=409, detail="A matching creator job already exists.")
    except SQLAlchemyError:
        raise HTTPException(status_code=503, detail="Could not persist creator job. Check database connectivity.")
    return {"job": json_safe_job(saved), "deduplicated": False}


@router.get("/jobs")
async def get_creator_jobs(
    authorization: str | None = Header(default=None),
    limit: int = 25,
):
    owner = _owner(authorization)
    require_durable_database()
    if not 1 <= limit <= 100:
        raise HTTPException(status_code=400, detail="limit must be between 1 and 100.")
    return {"jobs": [json_safe_job(row) for row in list_jobs(owner, limit)]}


@router.get("/jobs/{job_id}")
async def get_creator_job(job_id: str, authorization: str | None = Header(default=None)):
    owner = _owner(authorization)
    require_durable_database()
    row = get_job(job_id, owner)
    if not row:
        raise HTTPException(status_code=404, detail="Creator job not found.")
    return {"job": json_safe_job(row)}


@router.post("/jobs/{job_id}/cancel")
async def cancel_creator_job(job_id: str, authorization: str | None = Header(default=None)):
    owner = _owner(authorization)
    require_durable_database()
    row = request_cancel(job_id, owner)
    if not row:
        raise HTTPException(status_code=404, detail="Creator job not found.")
    return {"job": json_safe_job(row), "message": "Cancellation requested. A running stage will stop at its next safe checkpoint."}
