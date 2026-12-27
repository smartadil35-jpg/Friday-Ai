from friday.agents import (
    AGENTS,
    build_trading_research_script_prompt,
    build_trading_shorts_prompt,
    choose_agent,
)


def test_agent_registry_has_expected_specialists():
    assert {"general", "research", "coding", "creative", "youtube", "social", "trading", "trader_series", "finance", "security", "quality", "earning"} <= set(AGENTS)


def test_trader_series_agent_is_selected_for_anime_life_story():
    assert choose_agent("Create a school life to trader lifestyle anime series") == "trader_series"


def test_trader_series_prompt_contains_school_origin_and_safe_age_progression():
    from friday.agents import build_trader_series_prompt

    prompt = build_trader_series_prompt(
        premise="A student dreams of becoming a disciplined trader.",
        episodes=8,
        episode_seconds=80,
    )
    assert "school-life" in prompt.lower()
    assert "classmates" in prompt.lower()
    assert "school" in prompt.lower()
    assert "each scene is exactly 10 seconds" in prompt.lower()


def test_router_selects_youtube():
    assert choose_agent("Give me YouTube Shorts ideas") == "youtube"


def test_router_selects_trading_for_channel_topics():
    assert choose_agent("Make a Hindi trading Shorts script about Nifty risk management") == "trading"
    assert choose_agent("Explain candlestick patterns") == "trading"
    assert choose_agent("Latest stock market news") == "trading"


def test_trading_shorts_prompt_uses_requested_topic_and_duration():
    prompt = build_trading_shorts_prompt(
        topic="Risk management for beginners",
        duration_seconds=35,
        language="Hindi"
    )
    assert "Risk management for beginners" in prompt
    assert "exactly about 35 seconds" in prompt
    assert "Language: Hindi." in prompt
    assert "vertical 9:16" in prompt


def test_trading_shorts_prompt_can_choose_evergreen_topic():
    prompt = build_trading_shorts_prompt()
    assert "Choose one evergreen beginner-friendly" in prompt
    assert "Do not require live market data" in prompt
    assert "no buy/sell signals" in prompt


def test_research_script_prompt_uses_supplied_evidence_and_citations():
    prompt = build_trading_research_script_prompt(
        topic="SEBI risk disclosures",
        sources=[{
            "title": "Official notice",
            "url": "https://example.org/notice",
            "excerpt": "Educational excerpt supplied by the caller."
        }],
        duration_seconds=40,
        language="Hindi"
    )
    assert "SEBI risk disclosures" in prompt
    assert "Official notice" in prompt
    assert "https://example.org/notice" in prompt
    assert "Use only claims supported by the supplied excerpts" in prompt
    assert "Target duration: about 40 seconds" in prompt


def test_research_script_without_sources_never_claims_live_research():
    prompt = build_trading_research_script_prompt()
    assert "No external source material was supplied" in prompt
    assert "not current news" in prompt
    assert "Do not claim current research or live verification" in prompt


def test_router_selects_coding():
    assert choose_agent("Help me debug this Python code") == "coding"


def test_router_falls_back_to_general():
    assert choose_agent("Hello Friday") == "general"


def test_router_selects_earning_operator_for_income_requests():
    assert choose_agent("FRIDAY, mujhe paisa kamane ka system bana do") == "earning"
    assert choose_agent("Prepare a freelance client proposal") == "earning"
    assert choose_agent("Find sponsorship opportunities for my channel") == "earning"\n    assert choose_agent("Build a zero budget dropshipping product research system") == "earning"\n    assert choose_agent("Help me validate an ecommerce product") == "earning"
