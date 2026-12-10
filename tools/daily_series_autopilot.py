"""Daily FRIDAY trading-series job: research, script, render, QA, scheduled upload."""
from __future__ import annotations
import json, os, subprocess, sys, time, urllib.error, urllib.request
from datetime import datetime, time as clock_time
from pathlib import Path
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "output"
IST = ZoneInfo("Asia/Kolkata")

class AutopilotError(RuntimeError):
    pass

def write_report(message: str) -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    lines = ["# FRIDAY Daily Series Run", "",
             f"- Timestamp (IST): {datetime.now(IST).isoformat(timespec='seconds')}",
             "- Status: BLOCKED", "", message]
    (OUT / "daily-series-status.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    summary = os.getenv("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as stream:
            stream.write("\n".join(lines) + "\n")

def request_json(url: str, method: str = "GET", payload: dict | None = None,
                 token: str | None = None, timeout: int = 60) -> dict:
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            result = json.loads(response.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", "replace")
        try:
            parsed = json.loads(body)
            detail = parsed.get("detail") or parsed.get("message")
        except (ValueError, AttributeError):
            detail = body[:500]
        raise AutopilotError(f"FRIDAY API returned HTTP {exc.code}: {detail or 'request failed'}") from exc
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        raise AutopilotError(f"FRIDAY API connection/response failed: {type(exc).__name__}") from exc
    if not isinstance(result, dict):
        raise AutopilotError("FRIDAY API returned an unexpected response.")
    return result

def required_env() -> dict[str, str]:
    names = ("FRIDAY_API_URL", "FRIDAY_LOGIN_USERNAME", "FRIDAY_LOGIN_PASSWORD",
             "YOUTUBE_CLIENT_ID", "YOUTUBE_CLIENT_SECRET", "YOUTUBE_REFRESH_TOKEN")
    missing = [name for name in names if not os.getenv(name, "").strip()]
    if missing:
        raise AutopilotError("Missing GitHub Actions secrets: " + ", ".join(missing)
            + ". Add them in repository Settings > Secrets and variables > Actions.")
    return {name: os.environ[name].strip() for name in names}

def build_package(env: dict[str, str]) -> tuple[dict, str]:
    base = env["FRIDAY_API_URL"].rstrip("/")
    login = request_json(base + "/auth/login", "POST", {
        "username": env["FRIDAY_LOGIN_USERNAME"], "password": env["FRIDAY_LOGIN_PASSWORD"]})
    token = login.get("access_token")
    if not isinstance(token, str) or not token:
        raise AutopilotError("FRIDAY login did not return a session token.")
    selected = os.getenv("FRIDAY_DAILY_MARKET", "").strip().lower()
    market = selected if selected in {"gold", "nasdaq"} else (
        "gold" if datetime.now(IST).timetuple().tm_yday % 2 == 0 else "nasdaq")
    data = request_json(base + "/trading/daily-series-package", "POST", {
        "market": market, "duration_seconds": 30, "language": "Hindi/Hinglish"},
        token=token, timeout=120)
    package, sources = data.get("package"), data.get("sources")
    if not isinstance(package, dict) or not isinstance(sources, list) or not sources:
        raise AutopilotError("FRIDAY did not return a complete package with source links.")
    for key in ("title", "narration", "captions"):
        if not package.get(key):
            raise AutopilotError(f"FRIDAY package is missing {key}.")
    if not isinstance(package["captions"], list) or not 4 <= len(package["captions"]) <= 7:
        raise AutopilotError("Caption validation failed; daily upload stopped.")
    package["market"], package["sources"] = market, sources
    package["generated_by"], package["model"] = data.get("agent", "FRIDAY"), data.get("model", "unknown")
    return package, market

def render_video(package: dict, market: str) -> Path:
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "daily_package.json").write_text(json.dumps(package, ensure_ascii=False, indent=2), encoding="utf-8")
    env = os.environ.copy()
    env.update({"VIDEO_MARKET": market.upper(), "VIDEO_TITLE": package["title"],
        "VIDEO_CAPTIONS": "\n".join(package["captions"]), "VIDEO_NARRATION": package["narration"],
        "VIDEO_DURATION": "30", "VIDEO_VOICE": os.getenv("VIDEO_VOICE", "hi-IN-MadhurNeural")})
    subprocess.run([sys.executable, str(ROOT / "tools" / "render_trading_short.py")],
                   cwd=ROOT, env=env, check=True, timeout=900)
    video, thumb = OUT / "friday_trading_short.mp4", OUT / "friday_thumbnail.png"
    if not video.is_file() or video.stat().st_size < 20_000:
        raise AutopilotError("Rendered MP4 is missing or invalid.")
    if not thumb.is_file() or thumb.stat().st_size < 1_000:
        raise AutopilotError("Rendered thumbnail is missing or invalid.")
    import imageio_ffmpeg
    check = subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-v", "error", "-i", str(video), "-f", "null", "-"],
        cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=180)
    if check.returncode != 0:
        raise AutopilotError("MP4 integrity check failed: " + check.stderr.decode("utf-8", "replace")[-500:])
    return video

def wait_for_six_pm() -> None:
    if os.getenv("GITHUB_EVENT_NAME") != "schedule":
        return
    now = datetime.now(IST)
    target = datetime.combine(now.date(), clock_time(18, 0), tzinfo=IST)
    cutoff = datetime.combine(now.date(), clock_time(18, 7), tzinfo=IST)
    if now > cutoff:
        raise AutopilotError("Render finished after 6:07 PM IST. No late upload was made.")
    while datetime.now(IST) < target:
        time.sleep(min(60, max(1, (target - datetime.now(IST)).total_seconds())))

def upload_youtube(video: Path, package: dict, env: dict[str, str]) -> dict:
    try:
        from google.auth.transport.requests import Request
        from google.oauth2.credentials import Credentials
        from googleapiclient.discovery import build
        from googleapiclient.http import MediaFileUpload
    except ImportError as exc:
        raise AutopilotError("YouTube uploader libraries are not installed.") from exc
    credentials = Credentials(token=None, refresh_token=env["YOUTUBE_REFRESH_TOKEN"],
        token_uri="https://oauth2.googleapis.com/token", client_id=env["YOUTUBE_CLIENT_ID"],
        client_secret=env["YOUTUBE_CLIENT_SECRET"],
        scopes=["https://www.googleapis.com/auth/youtube.upload"])
    try:
        credentials.refresh(Request())
        youtube = build("youtube", "v3", credentials=credentials, cache_discovery=False)
        channels = youtube.channels().list(part="id", mine=True).execute().get("items", [])
        if not channels:
            raise AutopilotError("YouTube OAuth returned no channel.")
        channel_id = channels[0]["id"]
        expected = os.getenv("YOUTUBE_EXPECTED_CHANNEL_ID", "").strip()
        if expected and expected != channel_id:
            raise AutopilotError("YouTube OAuth resolved to a different channel. Upload cancelled.")
        visibility = os.getenv("FRIDAY_YOUTUBE_VISIBILITY", "unlisted").lower()
        if visibility not in {"private", "unlisted", "public"}:
            raise AutopilotError("YouTube visibility must be private, unlisted, or public.")
        if visibility == "public" and os.getenv("FRIDAY_ALLOW_PUBLIC_UPLOAD", "false").lower() != "true":
            raise AutopilotError("Public uploads are disabled. Enable the explicit public-upload setting first.")
        sources = "\n".join(f"{s.get('title','Source')} ({s.get('published_date','date n/a')}): {s.get('url','')}"
                            for s in package["sources"])
        tags = [tag.strip().lstrip("#")[:40] for tag in package.get("hashtags", []) if isinstance(tag, str)][:10]
        description = (package.get("description", "") + "\n\nSources checked by FRIDAY:\n" + sources
            + "\n\nEducational content only. Not investment advice. Verify current facts before making financial decisions."
            + ("\n\n" + " ".join("#" + t for t in tags) if tags else ""))[:5000]
        body = {"snippet": {"title": package["title"][:100], "description": description,
            "tags": tags, "categoryId": "27", "defaultLanguage": "hi"},
            "status": {"privacyStatus": visibility, "selfDeclaredMadeForKids": False}}
        media = MediaFileUpload(str(video), mimetype="video/mp4", chunksize=8*1024*1024, resumable=True)
        result = youtube.videos().insert(part="snippet,status", body=body, media_body=media).execute()
        video_id = result.get("id")
        if not video_id:
            raise AutopilotError("YouTube did not return a video ID.")
        return {"video_id": video_id, "channel_id": channel_id, "visibility": visibility,
                "watch_url": "https://www.youtube.com/watch?v=" + video_id}
    except AutopilotError:
        raise
    except Exception as exc:
        raise AutopilotError("YouTube upload failed: " + type(exc).__name__ + ". Check OAuth and quota.") from exc

def main() -> int:
    try:
        env = required_env()
        package, market = build_package(env)
        video = render_video(package, market)
        wait_for_six_pm()
        uploaded = upload_youtube(video, package, env)
        details = {"market": market, "title": package["title"], **uploaded,
            "source_count": len(package["sources"]),
            "renderer": "caption-led motion graphics + Hindi TTS; AI scene animation/lip-sync not included"}
        OUT.mkdir(parents=True, exist_ok=True)
        (OUT / "youtube_upload.json").write_text(json.dumps(details, indent=2), encoding="utf-8")
        lines = ["# FRIDAY Daily Series Run", "", "- Status: UPLOADED",
            f"- Completed (IST): {datetime.now(IST).isoformat(timespec='seconds')}",
            f"- Market: {market.upper()}", f"- Title: {package['title']}",
            f"- Visibility: {uploaded['visibility']}", f"- YouTube: {uploaded['watch_url']}",
            f"- Verified sources: {len(package['sources'])}",
            "- Video pipeline: caption-led motion graphics with Hindi neural TTS; no AI character animation or lip-sync yet."]
        (OUT / "daily-series-status.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
        summary = os.getenv("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as stream:
                stream.write("\n".join(lines) + "\n")
        return 0
    except Exception as exc:
        OUT.mkdir(parents=True, exist_ok=True)
        write_report(f"Automation stopped safely: {exc}")
        print(f"::error::{exc}")
        return 1

if __name__ == "__main__":
    raise SystemExit(main())
