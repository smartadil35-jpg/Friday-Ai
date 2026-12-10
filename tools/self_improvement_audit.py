"""Daily quality audit that writes improvement recommendations without self-modifying releases."""
from __future__ import annotations
import os, subprocess, sys, json, urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "output"
OUT.mkdir(parents=True, exist_ok=True)

def run(label: str, command: list[str]) -> tuple[bool, str]:
    result = subprocess.run(command, cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    output = (result.stdout or "").strip()
    section = f"### {label}\n\n- Result: {'PASS' if result.returncode == 0 else 'FAIL'}\n\n{output[-5000:]}"
    return result.returncode == 0, section

def recent_failures() -> list[dict]:
    repo, token = os.getenv("GITHUB_REPOSITORY", ""), os.getenv("GITHUB_TOKEN", "")
    if not repo or not token:
        return []
    req = urllib.request.Request(f"https://api.github.com/repos/{repo}/actions/runs?per_page=20",
        headers={"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json"})
    try:
        with urllib.request.urlopen(req, timeout=20) as response:
            data = json.loads(response.read().decode("utf-8"))
        return [{"name": r.get("name"), "status": r.get("conclusion"),
                 "created_at": r.get("created_at"), "url": r.get("html_url")}
                for r in data.get("workflow_runs", [])
                if r.get("conclusion") in {"failure", "cancelled", "timed_out"}][:8]
    except Exception:
        return []

def main() -> int:
    results = [
        run("Python compile check", [sys.executable, "-m", "compileall", "-q", "backend/friday", "tools"]),
        run("Backend regression tests", [sys.executable, "-m", "pytest", "-q", "backend/tests"]),
    ]
    failures = recent_failures()
    report = ["# FRIDAY Self-Improvement Audit", "",
        f"- Created: {datetime.now(timezone.utc).isoformat(timespec='seconds')}",
        f"- Commit: {os.getenv('GITHUB_SHA', 'local run')}",
        "",
        "This routine checks reliability and records improvement opportunities. It does not directly rewrite or deploy production code.",
        "", *[section for _, section in results], "", "## Recent GitHub Actions failures", ""]
    if failures:
        report.extend(f"- {x['name']}: {x['status']} · {x['created_at']} · {x['url']}" for x in failures)
    else:
        report.append("- No recent failed runs were returned (or Actions API access was unavailable).")
    report.extend(["", "## Next improvement loop", "",
        "- Reproduce each failing test or workflow before changing code.",
        "- Add a regression test for every confirmed bug.",
        "- Verify source dates, financial claims, media integrity and upload status.",
        "- Keep secrets server-side and review proposed code changes before deployment.", ""])
    text = "\n".join(report)
    (OUT / "self-improvement-report.md").write_text(text, encoding="utf-8")
    summary = os.getenv("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as stream:
            stream.write(text)
    return 0 if all(ok for ok, _ in results) else 1

if __name__ == "__main__":
    raise SystemExit(main())
