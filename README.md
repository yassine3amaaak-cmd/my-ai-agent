# My AI Agent

Secure starter for a personal AI agent backend and Supabase schema.

The server uses an OpenAI-compatible cloud provider; it does not run Ollama or download a local model.

## Safety model

- No credentials are committed. Copy `.env.example` to `.env` only for local use.
- Production authentication validates Supabase access tokens against the project JWKS endpoint.
- `AUTH_DISABLED=true` is for local smoke tests only and must never be used in a public Space.
- The API never performs silent Android APK installation. The Android client must request user approval and launch the official PackageInstaller UI.

## Supabase

Run `supabase/schema.sql` in the Supabase SQL Editor. Create users through Supabase Auth; the profile trigger creates the application profile.

## Local server

```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r server/requirements.txt
cp .env.example .env
# For local smoke tests only: AUTH_DISABLED=true
uvicorn server.agent_server:app --reload --port 7860
```

Health check: `GET /health`.

## Render / Koyeb

Use `render.yaml` or the equivalent Docker service configuration. Add `OPENAI_API_BASE`, `OPENAI_API_KEY`, and `MODEL_NAME` as secrets. For OpenRouter, use `https://openrouter.ai/api/v1`; for Groq, use `https://api.groq.com/openai/v1`. Never commit `.env` or provider keys.
