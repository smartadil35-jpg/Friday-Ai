from friday.agents import (
    AGENTS,
    build_trading_research_script_prompt,
    build_trading_shorts_prompt,
    choose_agent,
)


def test_agent_registry_has_expected_specialists():
    assert {
        "general", "research", "coding", "creative", "youtube", "trading",
        "finance", "security", "video_generator", "video_editor", "website_developer",
        "instagram_manager", "upwork_freelancer", "facebook_manager", "x_twitter_manager",
    } <= set(AGENTS)


def test_router_selects_youtube():
    assert choose_agent("Give me YouTube Shorts ideas") == "youtube"


def test_router_selects_trading_for_channel_topics():
    assert choose_agent("Make a Hindi trading Shorts script about Nifty risk management") == "trading"
    assert choose_agent("Explain candlestick patterns") == "trading"
    assert choose_agent("Latest stock market news") == "trading"


def test_router_selects_video_generator_for_video_creation_even_on_trading_topics():
    assert choose_agent("Video banao about trading psychology") == "video_generator"
    assert choose_agent("Create a 10 second video about Nifty risk management") == "video_generator"


def test_router_selects_video_editor_for_editing_requests():
    assert choose_agent("Edit my video and add subtitles and music") == "video_editor"
    assert choose_agent("Mere clips ko trim aur merge karo") == "video_editor"
    assert choose_agent("Make a video about travel") == "video_generator"


def test_video_editor_agent_supports_multi_genre_editing():
    prompt = AGENTS["video_editor"].system_prompt
    assert "multi-genre" in prompt
    assert "ordered timeline" in prompt
    assert "caption wording" in prompt
    assert "Never claim a plan has been applied" in prompt


def test_video_generator_has_precise_lip_sync_and_scene_timing():
    prompt = AGENTS["video_generator"].system_prompt
    assert "exactly 10-second" in prompt
    assert "each syllable aligned to mouth movement" in prompt
    assert "Never claim a video has rendered" in prompt


def test_router_selects_website_developer_for_website_requests():
    assert choose_agent("Website banao for my trading education channel") == "website_developer"


def test_router_selects_instagram_manager_for_instagram_content():
    assert choose_agent("Create an Instagram post about trading psychology") == "instagram_manager"


def test_router_selects_facebook_manager_for_facebook_content():
    assert choose_agent("Prepare a Facebook Page post about stock market basics") == "facebook_manager"


def test_router_selects_x_twitter_manager_for_x_posts_and_threads():
    assert choose_agent("Draft an X thread about trading psychology") == "x_twitter_manager"
    assert choose_agent("Create a Twitter post about new video editing tips") == "x_twitter_manager"


def test_router_selects_upwork_freelancer_for_upwork_tasks():
    assert choose_agent("Find Upwork projects and draft client proposals") == "upwork_freelancer"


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
