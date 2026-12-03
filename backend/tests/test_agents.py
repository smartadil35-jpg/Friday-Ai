from friday.agents import AGENTS, build_trading_shorts_prompt, choose_agent


def test_agent_registry_has_expected_specialists():
    assert {"general", "research", "coding", "creative", "youtube", "trading", "finance", "security"} <= set(AGENTS)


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


def test_router_selects_coding():
    assert choose_agent("Help me debug this Python code") == "coding"


def test_router_falls_back_to_general():
    assert choose_agent("Hello Friday") == "general"
