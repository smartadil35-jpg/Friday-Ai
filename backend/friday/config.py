"""Environment-based configuration. Never commit API keys."""
import os

LLM_BASE_URL = os.getenv("FRIDAY_LLM_BASE_URL", "https://api.openai.com/v1").rstrip("/")
LLM_API_KEY = os.getenv("FRIDAY_LLM_API_KEY", "")
LLM_MODEL = os.getenv("FRIDAY_LLM_MODEL", "gpt-4o-mini")

TAVILY_API_KEY = os.getenv("TAVILY_API_KEY", "")
