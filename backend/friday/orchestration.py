"""Deterministic task planner for bounded specialist hand-offs and QA."""
from .agents import choose_agent


def build_task_plan(message: str) -> list[str]:
    """Plan a small workflow; multi-specialist work always receives a QA pass."""
    text = message.lower()
    # Keep the dedicated long-form anime showrunner ahead of generic YouTube/trading routing.
    if choose_agent(message) == "trader_series":
        return ["trader_series", "quality"]
    wants_youtube = any(x in text for x in ("youtube", "shorts", "video script", "youtube video"))
    wants_social = any(x in text for x in ("instagram", "insta", "reels"))
    wants_research = any(x in text for x in ("research", "latest", "sources", "verify", "investigate"))
    wants_code = any(x in text for x in ("code", "python", "javascript", "github", "api", "debug"))
    wants_security = any(x in text for x in ("security", "secure", "privacy", "vulnerability", "review permissions"))
    wants_creation = any(x in text for x in ("write", "draft", "script", "create", "build", "make"))

    plan = []
    if wants_research:
        plan.append("research")
    if wants_code:
        plan.append("coding")
    if wants_security:
        plan.append("security")
    if wants_youtube:
        plan.append("youtube")
    elif wants_social:
        plan.append("social")
    elif wants_creation and wants_research:
        plan.append("creative")

    if not plan:
        return [choose_agent(message)]
    # Keep plans bounded and deterministic; avoid duplicate specialist calls.
    unique_plan = list(dict.fromkeys(plan))[:3]
    if len(unique_plan) > 1:
        unique_plan.append("quality")
    return unique_plan
