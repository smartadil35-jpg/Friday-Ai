"""Separate FRIDAY Creator Autopilot generation and upload worker."""
from __future__ import annotations

import importlib
import logging
import os
import signal
import socket
import time
import uuid
from typing import Callable

from .database import (
    cancellation_checkpoint, claim_next_job, claim_upload_job,
    fail_job, fail_upload_job, finish_upload_job, heartbeat_job,
    json_safe_job, mark_cancelled_by_worker, pause_job_for_review,
    update_job_stage,
)

logger = logging.getLogger("friday.creator_worker")
_shutdown_requested = False


def _request_shutdown(signum, frame) -> None:
    global _shutdown_requested
    _shutdown_requested = True
    logger.info("Received signal %s; will stop after the current job finishes.", signum)


POLL_SECONDS = max(1, int(os.getenv("CREATOR_WORKER_POLL_SECONDS", "5")))
LEASE_SECONDS = max(30, int(os.getenv("CREATOR_WORKER_LEASE_SECONDS", "180")))
MAX_ATTEMPTS = max(1, int(os.getenv("CREATOR_WORKER_MAX_ATTEMPTS", "3")))


def load_pipeline() -> Callable:
    target = os.getenv("FRIDAY_CREATOR_PIPELINE", "friday.creator_pipeline:run").strip()
    if ":" not in target:
        raise RuntimeError("FRIDAY_CREATOR_PIPELINE must use the module:function format.")
    module_name, function_name = target.split(":", 1)
    pipeline = getattr(importlib.import_module(module_name), function_name, None)
    if not callable(pipeline):
        raise RuntimeError("Configured Creator pipeline target is not callable.")
    return pipeline


def _worker_callbacks(job_id: str, worker_id: str):
    def checkpoint() -> None:
        cancellation_checkpoint(job_id, worker_id)

    def set_stage(stage: str, result_patch: dict | None = None) -> None:
        update_job_stage(job_id, worker_id, stage, result_patch)
        if not heartbeat_job(job_id, worker_id, LEASE_SECONDS):
            raise RuntimeError("Worker lease lost during stage update")

    def heartbeat() -> None:
        checkpoint()
        if not heartbeat_job(job_id, worker_id, LEASE_SECONDS):
            raise RuntimeError("Worker lease lost during pipeline execution")

    return set_stage, checkpoint, heartbeat


def run_once(worker_id: str, pipeline: Callable) -> bool:
    job = claim_next_job(worker_id, lease_seconds=LEASE_SECONDS, max_attempts=MAX_ATTEMPTS)
    if not job:
        return False
    job_id = job["id"]
    set_stage, checkpoint, heartbeat = _worker_callbacks(job_id, worker_id)
    try:
        checkpoint()
        result = pipeline(
            job=json_safe_job(job),
            set_stage=set_stage,
            checkpoint=checkpoint,
            heartbeat=heartbeat,
        )
        if not isinstance(result, dict):
            raise TypeError("Creator pipeline must return a result dictionary")
        checkpoint()
        request = job.get("request_json") or {}
        pause_job_for_review(
            job_id, worker_id, result,
            auto_upload_enabled=bool(request.get("auto_upload_after_120_seconds", False)),
            visibility=str(request.get("visibility") or "private"),
            delay_seconds=120,
        )
        logger.info("Creator job %s is ready for owner review", job_id)
    except InterruptedError:
        mark_cancelled_by_worker(job_id, worker_id)
        logger.info("Creator job %s was cancelled", job_id)
    except Exception as exc:
        logger.exception("Creator job %s failed", job_id)
        fail_job(job_id, worker_id, f"{type(exc).__name__}: {exc}", MAX_ATTEMPTS)
    return True


def run_upload_once(worker_id: str) -> bool:
    job = claim_upload_job(worker_id, lease_seconds=LEASE_SECONDS)
    if not job:
        return False
    job_id = job["id"]
    owner_id = job["owner_id"]
    set_stage, checkpoint, heartbeat = _worker_callbacks(job_id, worker_id)
    try:
        checkpoint()
        result = job.get("result_json") or {}
        approval = result.get("approval") or {}
        visibility = str(approval.get("visibility") or "private")
        import asyncio
        from .youtube_publisher import upload_job_video
        uploaded = asyncio.run(upload_job_video(
            job, owner_id, visibility, set_stage, heartbeat
        ))
        finish_upload_job(job_id, worker_id, uploaded)
        logger.info("Creator job %s uploaded to YouTube as %s", job_id, uploaded.get("video_id"))
    except InterruptedError:
        mark_cancelled_by_worker(job_id, worker_id)
        logger.info("YouTube upload for creator job %s was cancelled before completion", job_id)
    except Exception as exc:
        logger.exception("YouTube upload for creator job %s failed", job_id)
        fail_upload_job(job_id, worker_id, f"{type(exc).__name__}: {exc}", MAX_ATTEMPTS)
    return True


def main() -> None:
    from .database import require_durable_database
    require_durable_database()
    upload_only = os.getenv("FRIDAY_UPLOAD_ONLY", "").strip().lower() in {"1", "true", "yes"}
    pipeline = None if upload_only else load_pipeline()
    signal.signal(signal.SIGTERM, _request_shutdown)
    signal.signal(signal.SIGINT, _request_shutdown)
    worker_id = f"{socket.gethostname()}-{uuid.uuid4().hex[:12]}"
    logger.info("FRIDAY Creator worker %s started", worker_id)

    # GitHub Actions uses a short-lived runner. Process at most one generation
    # job and one upload job per invocation, then exit cleanly.
    if os.getenv("FRIDAY_WORKER_ONCE", "").strip().lower() in {"1", "true", "yes"}:
        try:
            processed = False if upload_only else run_once(worker_id, pipeline)
            uploaded = run_upload_once(worker_id)
            logger.info("One-shot worker finished (generation=%s, upload=%s)", processed, uploaded)
        except Exception:
            logger.exception("One-shot worker failed")
            raise
        return

    while not _shutdown_requested:
        try:
            if not upload_only and run_once(worker_id, pipeline):
                continue
            if run_upload_once(worker_id):
                continue
            time.sleep(POLL_SECONDS)
        except Exception:
            logger.exception("Worker loop error")
            time.sleep(POLL_SECONDS)


if __name__ == "__main__":
    logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
    main()
