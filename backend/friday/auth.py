"""Small stdlib-only password login and signed bearer sessions for FRIDAY."""
import base64
import hashlib
import hmac
import json
import os
import time

# A month-long signed session allows the owner's scheduled background pipeline
# to run across days without storing the account password on the Android device.
# The client encrypts this bearer token with an Android Keystore AES-GCM key.
TOKEN_TTL_SECONDS = 30 * 24 * 60 * 60


def auth_configured() -> bool:
    username = os.getenv("FRIDAY_LOGIN_USERNAME", "").strip()
    password = os.getenv("FRIDAY_LOGIN_PASSWORD", "")
    secret = os.getenv("FRIDAY_AUTH_SECRET", "").encode()
    return bool(username and len(password) >= 12 and len(secret) >= 32)


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _unb64(value: str) -> bytes:
    return base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))


def verify_login(username: str, password: str) -> bool:
    expected_user = os.getenv("FRIDAY_LOGIN_USERNAME", "")
    expected_password = os.getenv("FRIDAY_LOGIN_PASSWORD", "")
    if not auth_configured():
        return False
    return hmac.compare_digest(username.encode(), expected_user.encode()) and hmac.compare_digest(
        password.encode(), expected_password.encode()
    )


def create_session(username: str, now: int | None = None) -> str:
    issued = int(time.time() if now is None else now)
    payload = _b64(json.dumps({
        "sub": username, "iat": issued, "exp": issued + TOKEN_TTL_SECONDS
    }, separators=(",", ":")).encode())
    signature = hmac.new(
        os.environ["FRIDAY_AUTH_SECRET"].encode(), payload.encode(), hashlib.sha256
    ).digest()
    return payload + "." + _b64(signature)


def verify_session(token: str, now: int | None = None) -> bool:
    if not auth_configured() or not token or len(token) > 2048 or "." not in token:
        return False
    try:
        payload, supplied_signature = token.split(".", 1)
        expected = hmac.new(
            os.environ["FRIDAY_AUTH_SECRET"].encode(), payload.encode(), hashlib.sha256
        ).digest()
        if not hmac.compare_digest(expected, _unb64(supplied_signature)):
            return False
        data = json.loads(_unb64(payload))
        current = int(time.time() if now is None else now)
        return (
            data.get("sub") == os.getenv("FRIDAY_LOGIN_USERNAME")
            and isinstance(data.get("exp"), int)
            and isinstance(data.get("iat"), int)
            and data["iat"] <= current + 60
            and data["exp"] > current
            and data["exp"] - data["iat"] <= TOKEN_TTL_SECONDS
        )
    except (ValueError, TypeError, KeyError, json.JSONDecodeError):
        return False
