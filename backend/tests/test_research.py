from fastapi.testclient import TestClient

from friday import main


client = TestClient(main.app)


def auth_headers(monkeypatch):
    monkeypatch.setenv("FRIDAY_LOGIN_USERNAME", "test-user")
    monkeypatch.setenv("FRIDAY_LOGIN_PASSWORD", "test-password")
    monkeypatch.setenv("FRIDAY_AUTH_SECRET", "test-signing-secret-that-is-long-enough")
    from friday.auth import create_session
    return {"Authorization": "Bearer " + create_session("test-user")}


def test_live_research_requires_server_side_tavily_key(monkeypatch):
    monkeypatch.setattr(main, "TAVILY_API_KEY", "")
    response = client.get("/trading/research-sources", headers=auth_headers(monkeypatch))
    assert response.status_code == 503
    assert "TAVILY_API_KEY" in response.json()["detail"]


def test_research_script_automatically_uses_live_sources(monkeypatch):
    monkeypatch.setattr(main, "TAVILY_API_KEY", "test-key")

    async def fake_search(topic=None, market="gold"):
        return [{
            "title": "Market update",
            "url": "https://example.com/market-update",
            "excerpt": "A source-provided market news excerpt.",
        }]

    async def fake_chat(request):
        assert request.agent == "trading"
        assert "Market update" in request.message
        assert "https://example.com/market-update" in request.message
        return main.ChatResponse(
            reply="Test script with source citation.",
            agent="trading",
            agent_name="Trading Education Studio",
            model="test-model",
        )

    monkeypatch.setattr(main, "search_trading_news", fake_search)
    monkeypatch.setattr(main, "chat", fake_chat)

    response = client.post("/trading/research-script", json={"topic": "Nifty"}, headers=auth_headers(monkeypatch))
    assert response.status_code == 200
    assert "source citation" in response.json()["reply"]


def test_market_source_filter_rejects_linkedin_and_unrelated_pages():
    assert not main._is_allowed_market_source(
        "https://www.linkedin.com/company/example",
        "Market update",
        "Nifty and Sensex overview",
    )
    assert not main._is_allowed_market_source(
        "https://www.moneycontrol.com/news/entertainment/story",
        "Film awards announced",
        "Entertainment industry update",
    )
    assert main._is_allowed_market_source(
        "https://www.moneycontrol.com/news/business/markets/nifty-update",
        "Nifty and Sensex market update",
        "Indian stock market trading activity",
    )


def test_published_date_requires_a_real_non_future_date():
    assert main._valid_published_date("2026-12-03T09:30:00Z") == "2026-12-03"
    assert main._valid_published_date("not-a-date") is None
    assert main._valid_published_date(None) is None


def test_research_source_accepts_provider_publication_date():
    source = main.ResearchSource(
        title="Nifty update",
        url="https://www.moneycontrol.com/news/markets/nifty",
        excerpt="Indian equity market update",
        published_date="2026-12-03",
    )
    assert source.published_date == "2026-12-03"


def test_market_source_filter_supports_gold_and_nasdaq_but_rejects_unknown_domains():
    assert main._is_allowed_market_source("https://www.kitco.com/news/gold-price", "Gold prices rise", "Bullion and XAU gold market update")
    assert main._is_allowed_market_source("https://www.nasdaq.com/articles/technology-stocks", "NASDAQ stocks: NVIDIA and Apple", "US technology shares market update")
    assert not main._is_allowed_market_source("https://example.com/gold", "Gold price update", "Bullion news")


def test_research_request_defaults_to_gold_and_accepts_nasdaq():
    assert main.TradingResearchRequest().market == "gold"
    assert main.TradingResearchRequest(market="nasdaq").market == "nasdaq"
