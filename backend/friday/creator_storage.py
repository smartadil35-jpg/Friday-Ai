"""S3-compatible durable storage for generated Creator Autopilot artifacts."""
from __future__ import annotations

import os
from pathlib import Path
from urllib.parse import urlparse

import boto3
from botocore.config import Config


def _settings() -> dict:
    bucket = os.getenv("FRIDAY_MEDIA_BUCKET", "").strip()
    access_key = os.getenv("FRIDAY_S3_ACCESS_KEY_ID", "").strip()
    secret_key = os.getenv("FRIDAY_S3_SECRET_ACCESS_KEY", "").strip()
    endpoint = os.getenv("FRIDAY_S3_ENDPOINT_URL", "").strip() or None
    region = os.getenv("FRIDAY_S3_REGION", "auto").strip() or "auto"
    if not all((bucket, access_key, secret_key)):
        raise RuntimeError(
            "Durable media storage is not configured. Set FRIDAY_MEDIA_BUCKET, "
            "FRIDAY_S3_ACCESS_KEY_ID and FRIDAY_S3_SECRET_ACCESS_KEY in Render. "
            "FRIDAY_S3_ENDPOINT_URL is required for S3-compatible providers such as R2."
        )
    if endpoint:
        parsed = urlparse(endpoint)
        if parsed.scheme != "https" or not parsed.hostname:
            raise RuntimeError("FRIDAY_S3_ENDPOINT_URL must be a valid HTTPS endpoint.")
    return {
        "bucket": bucket, "access_key": access_key, "secret_key": secret_key,
        "endpoint": endpoint, "region": region,
    }


def storage_configured() -> bool:
    try:
        _settings()
        return True
    except RuntimeError:
        return False


def _client():
    config = _settings()
    return boto3.client(
        "s3",
        endpoint_url=config["endpoint"],
        region_name=config["region"],
        aws_access_key_id=config["access_key"],
        aws_secret_access_key=config["secret_key"],
        config=Config(signature_version="s3v4", s3={"addressing_style": "path"}),
    )


def upload_file(local_path: str | Path, key: str, content_type: str,
                progress_callback=None) -> str:
    path = Path(local_path)
    if not path.is_file() or path.stat().st_size <= 0:
        raise RuntimeError("Refusing to upload an empty or missing media artifact.")
    if not key or key.startswith("/") or ".." in Path(key).parts:
        raise ValueError("Invalid media object key.")
    bucket = _settings()["bucket"]
    _client().upload_file(
        str(path), bucket, key,
        ExtraArgs={"ContentType": content_type},
        Callback=progress_callback,
    )
    return key


def download_file(key: str, local_path: str | Path) -> Path:
    if not key or key.startswith("/") or ".." in Path(key).parts:
        raise ValueError("Invalid media object key.")
    destination = Path(local_path)
    destination.parent.mkdir(parents=True, exist_ok=True)
    _client().download_file(_settings()["bucket"], key, str(destination))
    if not destination.is_file() or destination.stat().st_size <= 0:
        raise RuntimeError("Stored media artifact was empty or unavailable.")
    return destination


def presigned_url(key: str, expires_seconds: int = 3600) -> str:
    if not key or key.startswith("/") or ".." in Path(key).parts:
        raise ValueError("Invalid media object key.")
    expires = max(60, min(int(expires_seconds), 604800))
    return _client().generate_presigned_url(
        "get_object",
        Params={"Bucket": _settings()["bucket"], "Key": key},
        ExpiresIn=expires,
    )



def assert_bucket_access() -> None:
    """Verify bucket credentials and permissions before spending video credits."""
    config = _settings()
    try:
        _client().head_bucket(Bucket=config["bucket"])
    except Exception as exc:
        raise RuntimeError(
            "Creator media bucket is unreachable. Verify FRIDAY_MEDIA_BUCKET, "
            "FRIDAY_S3_ENDPOINT_URL and the bucket access credentials in Render."
        ) from exc
