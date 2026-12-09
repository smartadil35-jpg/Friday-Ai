"""Environment-based configuration. Never commit API keys."""
import os

# Dedicated OpenAI credentials take precedence when configured. Keep the key
# server-side; never expose it to the Android app or browser.
OPENAI_API_KEY = os.getenv("OPENAI_API_KEY", "").strip()
OPENAI_MODEL = os.getenv("OPENAI_MODEL", "gpt-6.2-astra").strip()

if OPENAI_API_KEY:
    LLM_BASE_URL = "https://api.openai.com/v1"
    LLM_API_KEY = OPENAI_API_KEY
    LLM_MODEL = OPENAI_MODEL
else:
    LLM_BASE_URL = os.getenv("FRIDAY_LLM_BASE_URL", "https://openrouter.ai/api/v1").rstrip("/")
    LLM_API_KEY = os.getenv("FRIDAY_LLM_API_KEY", "")
    LLM_MODEL = os.getenv("FRIDAY_LLM_MODEL", "openrouter/free")

TAVILY_API_KEY = os.getenv("TAVILY_API_KEY", "")
