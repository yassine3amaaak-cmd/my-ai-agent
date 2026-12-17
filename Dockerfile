FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PORT=10000

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates procps tini \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY server/requirements.txt /app/requirements.txt
RUN pip install -r /app/requirements.txt \
    && python -m playwright install --with-deps chromium

COPY server/agent_server.py /app/agent_server.py
COPY .env.example /app/.env.example

RUN useradd --create-home --shell /bin/bash appuser \
    && mkdir -p /tmp/my-ai-agent \
    && chown -R appuser:appuser /app /tmp/my-ai-agent

# Ollama needs access to its model directory; keep the container simple for HF Spaces.
EXPOSE 7860
ENTRYPOINT ["/usr/bin/tini", "--"]
CMD ["uvicorn", "agent_server:app", "--host", "0.0.0.0", "--port", "10000"]
