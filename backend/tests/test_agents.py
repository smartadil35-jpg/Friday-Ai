from friday.agents import AGENTS, choose_agent

def test_agent_registry_has_expected_specialists():
    assert {"general", "research", "coding", "creative", "youtube", "finance", "security"} <= set(AGENTS)

def test_router_selects_youtube():
    assert choose_agent("Give me YouTube Shorts ideas") == "youtube"

def test_router_selects_coding():
    assert choose_agent("Help me debug this Python code") == "coding"

def test_router_falls_back_to_general():
    assert choose_agent("Hello Friday") == "general"
