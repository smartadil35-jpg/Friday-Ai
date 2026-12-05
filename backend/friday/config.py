"""Environment-based configuration. Never commit API keys."""
import os

LLM_BASE_URL = os.getenv("FRIDAY_LLM_BASE_URL", "https://openrouter.ai/api/v1").rstrip("/")
LLM_API_KEY = os.getenv("FRIDAY_LLM_API_KEY", "")
LLM_MODEL = os.getenv("FRIDAY_LLM_MODEL", "openrouter/free")

TAVILY_API_KEY = os.getenv("TAVILY_API_KEY", "")
