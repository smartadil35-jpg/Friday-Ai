"""FRIDAY API: provider-compatible chat endpoint and agent routing."""
import os
import httpx
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field
from .agents import AGENTS, choose_agent
from .config import LLM_API_KEY, LLM_BASE_URL, LLM_MODEL

app = FastAPI(title="FRIDAY AI API", version="0.2.0",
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

class ChatResponse(BaseModel):
    reply: str
    agent: str
    agent_name: str
    model: str

@app.get("/health")
async def health():
    return {"status": "ok", "service": "friday-api", "version": "0.2.0",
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
            detail = "OpenAI rejected the API key (401). Check FRIDAY_LLM_API_KEY."
        elif status == 403:
            detail = "OpenAI denied access (403). Check project permissions and API access."
        elif status == 429:
            detail = "OpenAI quota or rate limit reached (429). Check API billing, credits, and usage limits."
        elif status == 400:
            detail = "OpenAI rejected the request (400). Check model name and project access."
        else:
            detail = f"OpenAI request failed (HTTP {status}). Check OpenAI API status and project settings."
        raise HTTPException(status_code=502, detail=detail) from exc
    except (httpx.HTTPError, KeyError, IndexError, ValueError):
        raise HTTPException(status_code=502, detail="Could not get a valid AI response")
    return ChatResponse(reply=reply, agent=agent_id,
                        agent_name=agent.name, model=LLM_MODEL)
