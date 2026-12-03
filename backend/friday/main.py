"""FRIDAY API: provider-compatible chat and trading content endpoints."""
import os
import httpx
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field
from .agents import (
    AGENTS,
    build_trading_research_script_prompt,
    build_trading_shorts_prompt,
    choose_agent,
)
from .config import LLM_API_KEY, LLM_BASE_URL, LLM_MODEL

app = FastAPI(title="FRIDAY AI API", version="0.4.0",
              description="Modular personal assistant backend")
origins = [x.strip() for x in os.getenv(
    "FRIDAY_ALLOWED_ORIGINS",
    "https://smartadil35-jpg.github.io"
).split(",") if x.strip()]
app.add_middleware(
    CORSMiddleware, allow_origins=origins, allow_credentials=False,
    allow_methods=["GET", "POST"], allow_headers=["Content-Type", "Authorization"]
)


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=12000)
    agent: str | None = None


class TradingShortRequest(BaseModel):
    topic: str | None = Field(default=None, max_length=240)
    duration_seconds: int = Field(default=30, ge=20, le=45)
    language: str = Field(default="Hindi/Hinglish", min_length=2, max_length=40)


class ResearchSource(BaseModel):
    title: str = Field(default="", max_length=200)
    url: str = Field(default="", max_length=500)
    excerpt: str = Field(default="", max_length=3000)


class TradingResearchRequest(BaseModel):
    topic: str | None = Field(default=None, max_length=240)
    sources: list[ResearchSource] = Field(default_factory=list, max_length=8)
    duration_seconds: int = Field(default=30, ge=20, le=45)
    language: str = Field(default="Hindi/Hinglish", min_length=2, max_length=40)


class ChatResponse(BaseModel):
    reply: str
    agent: str
    agent_name: str
    model: str


@app.get("/health")
async def health():
    return {"status": "ok", "service": "friday-api", "version": "0.4.0",
            "ai_configured": bool(LLM_API_KEY)}


@app.get("/agents")
async def agents():
    return {"agents": [
        {"id": key, "name": agent.name, "description": agent.description}
        for key, agent in AGENTS.items()
    ]}


@app.post("/chat", response_model=ChatResponse)
async def chat(request: ChatRequest):
    agent_id = request.agent or choose_agent(request.message)
    if agent_id not in AGENTS:
        raise HTTPException(status_code=400, detail="Unknown agent")
    if not LLM_API_KEY:
        raise HTTPException(status_code=503,
            detail="AI provider is not configured on the server.")
    agent = AGENTS[agent_id]
    payload = {
        "model": LLM_MODEL,
        "messages": [
            {"role": "system", "content": agent.system_prompt},
            {"role": "user", "content": request.message}
        ],
        "temperature": 0.5
    }
    headers = {"Authorization": f"Bearer {LLM_API_KEY}"}
    try:
        async with httpx.AsyncClient(timeout=45.0) as client:
            response = await client.post(
                f"{LLM_BASE_URL}/chat/completions", json=payload, headers=headers
            )
            response.raise_for_status()
            data = response.json()
            reply = data["choices"][0]["message"]["content"]
            if not isinstance(reply, str) or not reply.strip():
                raise ValueError("Empty model response")
    except httpx.HTTPStatusError as exc:
        status = exc.response.status_code
        if status == 401:
            detail = "AI provider rejected the API key (401). Check the server-side FRIDAY_LLM_API_KEY."
        elif status == 403:
            detail = "AI provider denied access (403). Check provider project permissions."
        elif status == 429:
            detail = "AI provider quota or rate limit reached (429). Check provider credits and usage limits."
        elif status == 400:
            detail = "AI provider rejected the request (400). Check the configured model name and provider access."
        else:
            detail = f"AI provider request failed (HTTP {status}). Check provider status and settings."
        raise HTTPException(status_code=502, detail=detail) from exc
    except (httpx.HTTPError, KeyError, IndexError, ValueError):
        raise HTTPException(status_code=502, detail="Could not get a valid AI response")
    return ChatResponse(reply=reply, agent=agent_id,
                        agent_name=agent.name, model=LLM_MODEL)


@app.post("/trading/shorts", response_model=ChatResponse)
async def trading_shorts(request: TradingShortRequest):
    """Generate an evergreen trading education Short brief and script."""
    prompt = build_trading_shorts_prompt(
        topic=request.topic,
        duration_seconds=request.duration_seconds,
        language=request.language
    )
    return await chat(ChatRequest(message=prompt, agent="trading"))


@app.post("/trading/research-script", response_model=ChatResponse)
async def trading_research_script(request: TradingResearchRequest):
    """Turn supplied source excerpts into a cited research summary and Short script."""
    prompt = build_trading_research_script_prompt(
        topic=request.topic,
        sources=[source.model_dump() for source in request.sources],
        duration_seconds=request.duration_seconds,
        language=request.language,
    )
    return await chat(ChatRequest(message=prompt, agent="trading"))
