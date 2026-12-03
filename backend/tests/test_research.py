from fastapi.testclient import TestClient

from friday import main


client = TestClient(main.app)


def test_live_research_requires_server_side_tavily_key(monkeypatch):
    monkeypatch.setattr(main, "TAVILY_API_KEY", "")
    response = client.get("/trading/research-sources")
    assert response.status_code == 503
    assert "TAVILY_API_KEY" in response.json()["detail"]


def test_research_script_automatically_uses_live_sources(monkeypatch):
    monkeypatch.setattr(main, "TAVILY_API_KEY", "test-key")

    async def fake_search(topic=None):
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

    response = client.post("/trading/research-script", json={"topic": "Nifty"})
    assert response.status_code == 200
    assert "source citation" in response.json()["reply"]
