"""Deterministic task planner for safe specialist hand-offs."""
from .agents import choose_agent


def build_task_plan(message: str) -> list[str]:
    """Return a small, bounded sequence of specialist prompt profiles."""
    text = message.lower()
    wants_youtube = any(x in text for x in ("youtube", "shorts", "video script", "youtube video"))
    wants_social = any(x in text for x in ("instagram", "insta", "reels"))
    wants_research = any(x in text for x in ("research", "latest", "sources", "verify", "investigate"))
    wants_code = any(x in text for x in ("code", "python", "javascript", "github", "api", "debug"))
    wants_security = any(x in text for x in ("security", "secure", "privacy", "vulnerability", "review permissions"))

    if wants_research and wants_social:
        return ["research", "social"]
    if wants_research and wants_youtube:
        return ["research", "youtube"]
    if wants_code and wants_security:
        return ["coding", "security"]
    if wants_research and any(x in text for x in ("write", "draft", "script", "create")):
        return ["research", "creative"]
    return [choose_agent(message)]
