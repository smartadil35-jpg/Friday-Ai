"""Separate FRIDAY Creator Autopilot worker process.

Set FRIDAY_CREATOR_PIPELINE to a Python import path like
"friday.creator_pipeline:run". The callable receives keyword arguments:
job, set_stage, checkpoint, heartbeat. No placeholder media or fake uploads
are generated when a real pipeline is not configured.
"""
from __future__ import annotations

import importlib
import logging
import os
import socket
import time
import uuid
from typing import Callable

from .database import (
    cancellation_checkpoint, mark_cancelled_by_worker, claim_next_job, fail_job, finish_job,
    heartbeat_job, json_safe_job, update_job_stage,
)

logger = logging.getLogger("friday.creator_worker")
POLL_SECONDS = max(1, int(os.getenv("CREATOR_WORKER_POLL_SECONDS", "5")))
LEASE_SECONDS = max(30, int(os.getenv("CREATOR_WORKER_LEASE_SECONDS", "180")))
MAX_ATTEMPTS = max(1, int(os.getenv("CREATOR_WORKER_MAX_ATTEMPTS", "3")))


def load_pipeline() -> Callable:
    target = os.getenv("FRIDAY_CREATOR_PIPELINE", "").strip()
    if not target or ":" not in target:
        raise RuntimeError(
            "FRIDAY_CREATOR_PIPELINE is not configured. Set it to a real "
            "module:function implementation before starting the worker."
        )
    module_name, function_name = target.split(":", 1)
    pipeline = getattr(importlib.import_module(module_name), function_name, None)
    if not callable(pipeline):
        raise RuntimeError("Configured Creator pipeline target is not callable.")
    return pipeline


def run_once(worker_id: str, pipeline: Callable) -> bool:
    job = claim_next_job(worker_id, lease_seconds=LEASE_SECONDS, max_attempts=MAX_ATTEMPTS)
    if not job:
        return False
    job_id = job["id"]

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
        finish_job(job_id, worker_id, result)
    except InterruptedError:
        # Persist cancellation if the stage callback detected it before a checkpoint.
        mark_cancelled_by_worker(job_id, worker_id)
        logger.info("Creator job %s cancellation was observed", job_id)
    except Exception as exc:
        logger.exception("Creator job %s failed", job_id)
        fail_job(job_id, worker_id, f"{type(exc).__name__}: {exc}", MAX_ATTEMPTS)
    return True


def main() -> None:
    from .database import require_durable_database
    require_durable_database()
    pipeline = load_pipeline()
    worker_id = f"{socket.gethostname()}-{uuid.uuid4().hex[:12]}"
    logger.info("FRIDAY Creator worker %s started", worker_id)
    while True:
        try:
            if not run_once(worker_id, pipeline):
                time.sleep(POLL_SECONDS)
        except Exception:
            logger.exception("Worker loop error")
            time.sleep(POLL_SECONDS)


if __name__ == "__main__":
    logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
    main()
