"""Durable FRIDAY Creator job store.

PostgreSQL is required in production. SQLite is supported for local tests only.
No API credentials or OAuth tokens are stored in plaintext.
"""
from __future__ import annotations

import json
import os
import sqlite3
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from urllib.parse import urlparse


ACTIVE_STATES = {"queued", "running", "ready_for_review", "awaiting_decision",
                 "uploading", "upload_unknown", "uploaded", "cancelled", "failed"}
JOB_COLUMNS = {
    "status", "stage", "progress", "result", "error", "attempts",
    "worker_id", "lease_until", "next_run_at", "upload_state",
    "upload_visibility", "youtube_video_id", "updated_at",
}


def utcnow() -> datetime:
    return datetime.now(timezone.utc)


def iso_now() -> str:
    return utcnow().isoformat()


def database_configured() -> bool:
    return bool(os.getenv("DATABASE_URL") or os.getenv("FRIDAY_DATABASE_URL"))


def _database_url() -> str:
    value = (os.getenv("DATABASE_URL") or os.getenv("FRIDAY_DATABASE_URL") or "").strip()
    if value.startswith("postgres://"):
        value = "postgresql://" + value[len("postgres://"):]
    return value


def _connect():
    url = _database_url()
    if not url:
        raise RuntimeError("DATABASE_URL is not configured. Add a persistent PostgreSQL database to FRIDAY.")
    if url.startswith("sqlite:///"):
        path = url[len("sqlite:///"):]
        conn = sqlite3.connect(path, timeout=15, isolation_level=None)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA busy_timeout=15000")
        conn.execute("PRAGMA foreign_keys=ON")
        return conn, "sqlite"
    if not url.startswith(("postgresql://", "postgresql+psycopg://")):
        raise RuntimeError("DATABASE_URL must use PostgreSQL in production.")
    try:
        import psycopg
    except ImportError as exc:
        raise RuntimeError("PostgreSQL driver is missing. Install psycopg[binary].") from exc
    if url.startswith("postgresql+psycopg://"):
        url = url.replace("postgresql+psycopg://", "postgresql://", 1)
    return psycopg.connect(url), "postgres"


@contextmanager
def connection():
    conn, dialect = _connect()
    try:
        yield conn, dialect
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def _execute(conn, dialect: str, sql: str, params=()):
    if dialect == "postgres":
        sql = sql.replace("?", "%s")
    return conn.execute(sql, params)


def _dict(cursor, row):
    if row is None:
        return None
    if isinstance(row, sqlite3.Row):
        return dict(row)
    return {column.name: value for column, value in zip(cursor.description, row)}


def _job(row: dict | None) -> dict | None:
    if row is None:
        return None
    item = dict(row)
    for key in ("payload", "result"):
        if item.get(key):
            try:
                item[key] = json.loads(item[key])
            except (TypeError, ValueError):
                item[key] = {}
        else:
            item[key] = {} if key == "payload" else None
    return item


def init_db() -> None:
    with connection() as (conn, dialect):
        statements = [
            """CREATE TABLE IF NOT EXISTS creator_jobs (
                id TEXT PRIMARY KEY,
                owner TEXT NOT NULL,
                idempotency_key TEXT NOT NULL,
                status TEXT NOT NULL,
                stage TEXT NOT NULL,
                progress INTEGER NOT NULL DEFAULT 0,
                payload TEXT NOT NULL,
                result TEXT,
                error TEXT,
                attempts INTEGER NOT NULL DEFAULT 0,
                worker_id TEXT,
                lease_until TEXT,
                next_run_at TEXT NOT NULL,
                upload_state TEXT,
                upload_visibility TEXT,
                youtube_video_id TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                UNIQUE(owner, idempotency_key)
            )""",
            """CREATE TABLE IF NOT EXISTS creator_job_events (
                id TEXT PRIMARY KEY,
                job_id TEXT NOT NULL,
                owner TEXT NOT NULL,
                event TEXT NOT NULL,
                detail TEXT,
                created_at TEXT NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS youtube_connections (
                owner TEXT PRIMARY KEY,
                channel_id TEXT NOT NULL,
                channel_title TEXT NOT NULL,
                encrypted_tokens TEXT NOT NULL,
                scopes TEXT NOT NULL,
                connected_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS youtube_oauth_states (
                state TEXT PRIMARY KEY,
                owner TEXT NOT NULL,
                expires_at TEXT NOT NULL
            )""",
        ]
        for statement in statements:
            _execute(conn, dialect, statement)
        _execute(conn, dialect, "CREATE INDEX IF NOT EXISTS idx_creator_jobs_claim ON creator_jobs(status, next_run_at, lease_until)")
        _execute(conn, dialect, "CREATE INDEX IF NOT EXISTS idx_creator_jobs_owner ON creator_jobs(owner, created_at)")
        _execute(conn, dialect, "CREATE INDEX IF NOT EXISTS idx_creator_events_job ON creator_job_events(job_id, created_at)")


def _event(conn, dialect, job_id: str, owner: str, event: str, detail: str | None = None):
    _execute(conn, dialect,
        "INSERT INTO creator_job_events(id,job_id,owner,event,detail,created_at) VALUES(?,?,?,?,?,?)",
        (str(uuid.uuid4()), job_id, owner, event, (detail or "")[:2000], iso_now()))


def create_job(owner: str, payload: dict, idempotency_key: str) -> tuple[dict, bool]:
    now = iso_now()
    job_id = str(uuid.uuid4())
    with connection() as (conn, dialect):
        _execute(conn, dialect, """INSERT INTO creator_jobs
            (id,owner,idempotency_key,status,stage,progress,payload,result,error,attempts,
             worker_id,lease_until,next_run_at,upload_state,upload_visibility,youtube_video_id,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(owner,idempotency_key) DO NOTHING""",
            (job_id, owner, idempotency_key, "queued", "queued", 0,
             json.dumps(payload, ensure_ascii=False), None, None, 0,
             None, None, now, None, None, None, now, now))
        cursor = _execute(conn, dialect,
            "SELECT * FROM creator_jobs WHERE owner=? AND idempotency_key=?",
            (owner, idempotency_key))
        row = _dict(cursor, cursor.fetchone())
        created = row["id"] == job_id
        if created:
            _event(conn, dialect, job_id, owner, "queued", "Creator Autopilot job accepted.")
        return _job(row), created


def get_job(owner: str, job_id: str) -> dict | None:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect, "SELECT * FROM creator_jobs WHERE owner=? AND id=?",
                          (owner, job_id))
        return _job(_dict(cursor, cursor.fetchone()))


def list_jobs(owner: str, limit: int = 20) -> list[dict]:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect,
            "SELECT * FROM creator_jobs WHERE owner=? ORDER BY created_at DESC LIMIT ?",
            (owner, max(1, min(limit, 50))))
        return [_job(_dict(cursor, row)) for row in cursor.fetchall()]


def update_job(job_id: str, owner: str, **fields) -> dict | None:
    fields = {key: value for key, value in fields.items() if key in JOB_COLUMNS}
    if "payload" in fields:
        fields["payload"] = json.dumps(fields["payload"], ensure_ascii=False)
    if "result" in fields and fields["result"] is not None:
        fields["result"] = json.dumps(fields["result"], ensure_ascii=False)
    fields["updated_at"] = iso_now()
    if "stage" in fields or "status" in fields:
        fields.setdefault("lease_until", (utcnow() + timedelta(minutes=3)).isoformat())
    with connection() as (conn, dialect):
        assignments = ",".join(f"{key}=?" for key in fields)
        params = list(fields.values()) + [job_id, owner]
        cursor = _execute(conn, dialect,
            f"UPDATE creator_jobs SET {assignments} WHERE id=? AND owner=?",
            tuple(params))
        if cursor.rowcount == 0:
            return None
        if "stage" in fields or "status" in fields:
            _event(conn, dialect, job_id, owner,
                   str(fields.get("stage") or fields.get("status")),
                   str(fields.get("error") or "")[:2000])
        cursor = _execute(conn, dialect,
            "SELECT * FROM creator_jobs WHERE id=? AND owner=?", (job_id, owner))
        return _job(_dict(cursor, cursor.fetchone()))


def claim_next_job(worker_id: str) -> dict | None:
    now = iso_now()
    lease = (utcnow() + timedelta(minutes=15)).isoformat()
    with connection() as (conn, dialect):
        if dialect == "sqlite":
            _execute(conn, dialect, "BEGIN IMMEDIATE")
        sql = """SELECT * FROM creator_jobs
                 WHERE (status='queued' AND next_run_at<=?)
                    OR (status='running' AND lease_until IS NOT NULL AND lease_until<?)
                 ORDER BY created_at ASC LIMIT 1"""
        if dialect == "postgres":
            sql += " FOR UPDATE SKIP LOCKED"
        cursor = _execute(conn, dialect, sql, (now, now))
        row = _dict(cursor, cursor.fetchone())
        if not row:
            return None
        attempts = int(row.get("attempts") or 0) + 1
        _execute(conn, dialect,
            """UPDATE creator_jobs SET status='running', worker_id=?, lease_until=?,
               attempts=?, updated_at=? WHERE id=?""",
            (worker_id, lease, attempts, now, row["id"]))
        _event(conn, dialect, row["id"], row["owner"], "worker_claimed",
               f"Worker {worker_id} claimed attempt {attempts}.")
        cursor = _execute(conn, dialect, "SELECT * FROM creator_jobs WHERE id=?", (row["id"],))
        return _job(_dict(cursor, cursor.fetchone()))


def heartbeat(job_id: str, worker_id: str) -> None:
    with connection() as (conn, dialect):
        _execute(conn, dialect,
            "UPDATE creator_jobs SET lease_until=?,updated_at=? WHERE id=? AND worker_id=? AND status='running'",
            ((utcnow() + timedelta(minutes=15)).isoformat(), iso_now(), job_id, worker_id))


def job_cancelled(job_id: str) -> bool:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect, "SELECT status FROM creator_jobs WHERE id=?", (job_id,))
        row = cursor.fetchone()
        return not row or row[0] == "cancelled"


def cancel_job(owner: str, job_id: str) -> dict | None:
    with connection() as (conn, dialect):
        _execute(conn, dialect,
            """UPDATE creator_jobs SET status='cancelled',stage='cancelled',lease_until=NULL,
               updated_at=? WHERE owner=? AND id=? AND status IN ('queued','running')""",
            (iso_now(), owner, job_id))
        cursor = _execute(conn, dialect, "SELECT * FROM creator_jobs WHERE owner=? AND id=?",
                          (owner, job_id))
        row = _dict(cursor, cursor.fetchone())
        if row and row["status"] == "cancelled":
            _event(conn, dialect, job_id, owner, "cancelled", "Owner cancelled the job.")
        return _job(row)


def append_job_event(owner: str, job_id: str, event: str, detail: str = "") -> None:
    with connection() as (conn, dialect):
        _event(conn, dialect, job_id, owner, event, detail)


def job_events(owner: str, job_id: str) -> list[dict]:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect,
            "SELECT event,detail,created_at FROM creator_job_events WHERE owner=? AND job_id=? ORDER BY created_at ASC",
            (owner, job_id))
        return [dict(row) if isinstance(row, sqlite3.Row) else
                {"event": row[0], "detail": row[1], "created_at": row[2]}
                for row in cursor.fetchall()]


def create_oauth_state(owner: str, state: str) -> None:
    with connection() as (conn, dialect):
        _execute(conn, dialect, "DELETE FROM youtube_oauth_states WHERE expires_at<?", (iso_now(),))
        _execute(conn, dialect,
            "INSERT INTO youtube_oauth_states(state,owner,expires_at) VALUES(?,?,?)",
            (state, owner, (utcnow() + timedelta(minutes=10)).isoformat()))


def consume_oauth_state(state: str) -> str | None:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect,
            "SELECT owner,expires_at FROM youtube_oauth_states WHERE state=?", (state,))
        row = cursor.fetchone()
        if not row:
            return None
        owner, expires_at = (row["owner"], row["expires_at"]) if isinstance(row, sqlite3.Row) else row
        _execute(conn, dialect, "DELETE FROM youtube_oauth_states WHERE state=?", (state,))
        if expires_at <= iso_now():
            return None
        return owner


def save_youtube_connection(owner: str, channel_id: str, channel_title: str,
                            encrypted_tokens: str, scopes: str) -> None:
    now = iso_now()
    with connection() as (conn, dialect):
        _execute(conn, dialect, """INSERT INTO youtube_connections
            (owner,channel_id,channel_title,encrypted_tokens,scopes,connected_at,updated_at)
            VALUES(?,?,?,?,?,?,?)
            ON CONFLICT(owner) DO UPDATE SET channel_id=excluded.channel_id,
            channel_title=excluded.channel_title,encrypted_tokens=excluded.encrypted_tokens,
            scopes=excluded.scopes,updated_at=excluded.updated_at""",
            (owner, channel_id, channel_title, encrypted_tokens, scopes, now, now))


def get_youtube_connection(owner: str) -> dict | None:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect,
            "SELECT * FROM youtube_connections WHERE owner=?", (owner,))
        row = _dict(cursor, cursor.fetchone())
        return row


def delete_youtube_connection(owner: str) -> None:
    with connection() as (conn, dialect):
        _execute(conn, dialect, "DELETE FROM youtube_connections WHERE owner=?", (owner,))


def reserve_upload(owner: str, job_id: str, visibility: str) -> dict:
    with connection() as (conn, dialect):
        sql = "SELECT * FROM creator_jobs WHERE owner=? AND id=?"
        if dialect == "postgres":
            sql += " FOR UPDATE"
        cursor = _execute(conn, dialect, sql, (owner, job_id))
        row = _dict(cursor, cursor.fetchone())
        if not row:
            raise ValueError("Creator job not found.")
        if row["status"] != "ready_for_review":
            raise ValueError("Only a quality-approved ready video can be uploaded.")
        if row.get("upload_state") in {"uploading", "uploaded", "upload_unknown"}:
            raise ValueError("This job already has an upload attempt. Check its status before retrying.")
        result = json.loads(row["result"] or "{}")
        if not (result.get("qa") or {}).get("passed"):
            raise ValueError("Quality check has not passed. Upload is blocked.")
        _execute(conn, dialect,
            """UPDATE creator_jobs SET status='uploading',stage='uploading',upload_state='uploading',
               upload_visibility=?,updated_at=? WHERE owner=? AND id=?""",
            (visibility, iso_now(), owner, job_id))
        _event(conn, dialect, job_id, owner, "upload_reserved",
               f"Owner approved YouTube upload with visibility={visibility}.")
        return _job({**row, "status": "uploading", "stage": "uploading",
                     "upload_state": "uploading", "upload_visibility": visibility})


def finish_upload(owner: str, job_id: str, video_id: str, video_url: str) -> dict | None:
    with connection() as (conn, dialect):
        cursor = _execute(conn, dialect,
            """UPDATE creator_jobs SET status='uploaded',stage='uploaded',upload_state='uploaded',
               youtube_video_id=?,updated_at=?,lease_until=NULL WHERE owner=? AND id=? AND upload_state='uploading'""",
            (video_id, iso_now(), owner, job_id))
        if cursor.rowcount:
            _event(conn, dialect, job_id, owner, "uploaded", video_url)
        cursor = _execute(conn, dialect, "SELECT * FROM creator_jobs WHERE owner=? AND id=?",
                          (owner, job_id))
        return _job(_dict(cursor, cursor.fetchone()))


def fail_upload_unknown(owner: str, job_id: str, detail: str) -> None:
    with connection() as (conn, dialect):
        _execute(conn, dialect,
            """UPDATE creator_jobs SET status='upload_unknown',stage='upload_unknown',
               upload_state='upload_unknown',error=?,updated_at=? WHERE owner=? AND id=? AND upload_state='uploading'""",
            (detail[:1000], iso_now(), owner, job_id))
        _event(conn, dialect, job_id, owner, "upload_unknown", detail[:1000])
