from __future__ import annotations

import asyncio
import gc
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import tempfile
import time
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Optional

import httpx
import jwt
import psutil
from fastapi import Depends, FastAPI, Header, HTTPException, Request, status
from pydantic import BaseModel, Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")
    supabase_url: str = ""
    supabase_key: str = ""
    auth_disabled: bool = False
    openai_api_base: str = "https://openrouter.ai/api/v1"
    openai_api_key: str = ""
    model_name: str = "qwen/qwen-2.5-coder-32b-instruct:free"
    max_file_bytes: int = 2_000_000
    temp_dir: str = "/tmp/my-ai-agent"
    apk_retention_hours: int = 24
    port: int = 7860


settings = Settings()
TEMP_ROOT = Path(settings.temp_dir).resolve()
TEMP_ROOT.mkdir(parents=True, exist_ok=True)
JWKS_URL = f"{settings.supabase_url.rstrip('/')}/auth/v1/.well-known/jwks.json" if settings.supabase_url else ""


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


class TaskInput(BaseModel):
    prompt: str = Field(min_length=1, max_length=50_000)
    task_type: str = Field(default="agent", pattern=r"^[a-zA-Z0-9_-]{1,40}$")
    approval_required: bool = True
    metadata: dict[str, Any] = Field(default_factory=dict)


class ApprovalInput(BaseModel):
    approved: bool


class ReplaceInput(BaseModel):
    path: str
    old: str = Field(min_length=1, max_length=200_000)
    new: str = Field(max_length=200_000)
    expected_replacements: int = Field(default=1, ge=1, le=100)


class BrowseInput(BaseModel):
    url: str = Field(pattern=r"^https?://", max_length=2048)


class AgentRuntime:
    def __init__(self) -> None:
        self.queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue()
        self.tasks: dict[str, dict[str, Any]] = {}
        self.worker_task: Optional[asyncio.Task[Any]] = None
        self.maintenance_task: Optional[asyncio.Task[Any]] = None
        self.kill_switch = False
        self._stop = asyncio.Event()

    async def start(self) -> None:
        self.worker_task = asyncio.create_task(self.worker(), name="task-worker")
        self.maintenance_task = asyncio.create_task(self.maintenance_loop(), name="maintenance")

    async def stop(self) -> None:
        self._stop.set()
        for task in (self.worker_task, self.maintenance_task):
            if task:
                task.cancel()
        await asyncio.gather(*(t for t in (self.worker_task, self.maintenance_task) if t), return_exceptions=True)

    async def worker(self) -> None:
        while not self._stop.is_set():
            item = await self.queue.get()
            task_id = item["id"]
            record = self.tasks.get(task_id)
            if not record:
                self.queue.task_done()
                continue
            try:
                if self.kill_switch:
                    raise RuntimeError("Emergency stop is active")
                record.update(status="running", started_at=utc_now())
                result = await run_agent_prompt(item["prompt"])
                record.update(status="completed", result=result, finished_at=utc_now())
            except asyncio.CancelledError:
                record.update(status="cancelled", finished_at=utc_now())
                raise
            except Exception as exc:
                record.update(status="failed", error=str(exc), finished_at=utc_now())
            finally:
                self.queue.task_done()

    async def maintenance_loop(self) -> None:
        while not self._stop.is_set():
            try:
                await asyncio.wait_for(self._stop.wait(), timeout=1800)
            except asyncio.TimeoutError:
                await maintenance()

    async def submit(self, item: dict[str, Any]) -> dict[str, Any]:
        self.tasks[item["id"]] = item
        await self.queue.put(item)
        return item


runtime = AgentRuntime()


async def run_agent_prompt(prompt: str) -> dict[str, Any]:
    """Call an OpenAI-compatible provider; return a safe diagnostic fallback if unavailable."""
    payload = {
        "model": settings.model_name,
        "messages": [{"role": "user", "content": prompt}],
        "stream": False,
        "temperature": 0.2,
    }
    if not settings.openai_api_key:
        return {"provider": "unconfigured", "text": "OPENAI_API_KEY is not configured; task was recorded safely."}
    try:
        async with httpx.AsyncClient(timeout=300) as client:
            response = await client.post(
                f"{settings.openai_api_base.rstrip('/')}/chat/completions",
                json=payload,
                headers={"Authorization": f"Bearer {settings.openai_api_key}", "Content-Type": "application/json"},
            )
            response.raise_for_status()
            data = response.json()
            choice = (data.get("choices") or [{}])[0]
            return {"provider": settings.openai_api_base, "model": settings.model_name, "text": (choice.get("message") or {}).get("content", "")}
    except Exception as exc:
        return {"provider": "unavailable", "text": "Ollama is not ready; task was recorded safely.", "diagnostic": str(exc)[:300]}


async def fetch_jwks() -> dict[str, Any]:
    if not JWKS_URL:
        raise HTTPException(status_code=503, detail="SUPABASE_URL is not configured")
    async with httpx.AsyncClient(timeout=10) as client:
        response = await client.get(JWKS_URL)
        response.raise_for_status()
        return response.json()


async def current_user(authorization: Optional[str] = Header(default=None)) -> str:
    if settings.auth_disabled:
        return "local-test-user"
    if not authorization or not authorization.lower().startswith("bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Bearer access token required")
    token = authorization.split(" ", 1)[1].strip()
    try:
        header = jwt.get_unverified_header(token)
        jwks = await fetch_jwks()
        key_data = next((key for key in jwks.get("keys", []) if key.get("kid") == header.get("kid")), None)
        if not key_data:
            raise ValueError("Unknown signing key")
        key = jwt.algorithms.RSAAlgorithm.from_jwk(json.dumps(key_data))
        claims = jwt.decode(token, key=key, algorithms=[header.get("alg", "RS256")], audience="authenticated")
        user_id = claims.get("sub")
        if not user_id:
            raise ValueError("Missing subject")
        return str(user_id)
    except Exception as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=f"Invalid access token: {exc}") from exc


def safe_path(relative_path: str) -> Path:
    candidate = (TEMP_ROOT / relative_path).resolve()
    if candidate != TEMP_ROOT and TEMP_ROOT not in candidate.parents:
        raise HTTPException(status_code=400, detail="Path escapes the workspace")
    return candidate


def stop_processes() -> int:
    stopped = 0
    current = os.getpid()
    for proc in psutil.process_iter(["pid", "name", "cmdline"]):
        try:
            if proc.info["pid"] == current:
                continue
            cmd = " ".join(proc.info.get("cmdline") or [])
            name = (proc.info.get("name") or "").lower()
            if any(word in f"{name} {cmd}".lower() for word in ("playwright", "chromium", "gradle", "zombie")):
                proc.terminate()
                stopped += 1
        except (psutil.NoSuchProcess, psutil.AccessDenied):
            continue
    return stopped


async def maintenance() -> dict[str, Any]:
    memory = psutil.virtual_memory()
    stopped = stop_processes()
    removed = 0
    cutoff = time.time() - settings.apk_retention_hours * 3600
    for path in TEMP_ROOT.rglob("*"):
        try:
            if path.is_file() and (path.suffix.lower() in {".apk", ".tmp", ".part"}) and path.stat().st_mtime < cutoff:
                path.unlink(missing_ok=True)
                removed += 1
        except (FileNotFoundError, PermissionError):
            continue
    if memory.percent >= 80:
        gc.collect()
        shutil.disk_usage(TEMP_ROOT)
    return {"memory_percent_before": memory.percent, "processes_stopped": stopped, "files_removed": removed}


@asynccontextmanager
async def lifespan(_: FastAPI):
    await runtime.start()
    yield
    await runtime.stop()


app = FastAPI(title="My AI Agent", version="0.1.0", lifespan=lifespan)


@app.get("/health")
async def health() -> dict[str, Any]:
    memory = psutil.virtual_memory()
    return {"ok": True, "queue_size": runtime.queue.qsize(), "memory_percent": memory.percent, "kill_switch": runtime.kill_switch, "model": settings.model_name, "provider_configured": bool(settings.openai_api_key)}


@app.post("/tasks", status_code=202)
async def create_task(payload: TaskInput, user_id: str = Depends(current_user)) -> dict[str, Any]:
    if runtime.kill_switch:
        raise HTTPException(status_code=423, detail="Emergency stop is active")
    task_id = hashlib.sha256(f"{user_id}:{time.time_ns()}".encode()).hexdigest()[:32]
    item = {"id": task_id, "user_id": user_id, **payload.model_dump(), "status": "queued", "created_at": utc_now()}
    if payload.approval_required:
        item["status"] = "awaiting_approval"
        runtime.tasks[task_id] = item
        return item
    return await runtime.submit(item)


@app.post("/tasks/{task_id}/approval")
async def approve_task(task_id: str, payload: ApprovalInput, user_id: str = Depends(current_user)) -> dict[str, Any]:
    item = runtime.tasks.get(task_id)
    if not item or item.get("user_id") != user_id:
        raise HTTPException(status_code=404, detail="Task not found")
    if item.get("status") != "awaiting_approval":
        raise HTTPException(status_code=409, detail="Task is not awaiting approval")
    if not payload.approved:
        item.update(status="cancelled", approval_status="rejected", finished_at=utc_now())
        return item
    item["approval_status"] = "approved"
    item["status"] = "queued"
    return await runtime.submit(item)


@app.get("/tasks/{task_id}")
async def get_task(task_id: str, user_id: str = Depends(current_user)) -> dict[str, Any]:
    item = runtime.tasks.get(task_id)
    if not item or item.get("user_id") != user_id:
        raise HTTPException(status_code=404, detail="Task not found")
    return item


@app.post("/kill-switch")
async def kill_switch(user_id: str = Depends(current_user)) -> dict[str, Any]:
    runtime.kill_switch = True
    for item in runtime.tasks.values():
        if item.get("user_id") == user_id and item.get("status") in {"queued", "awaiting_approval"}:
            item.update(status="cancelled", finished_at=utc_now())
    return {"ok": True, "kill_switch": True}


@app.post("/kill-switch/reset")
async def reset_kill_switch(user_id: str = Depends(current_user)) -> dict[str, Any]:
    runtime.kill_switch = False
    return {"ok": True, "kill_switch": False, "user_id": user_id}


@app.post("/files/read")
async def read_file(path: str, user_id: str = Depends(current_user)) -> dict[str, Any]:
    target = safe_path(path)
    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=404, detail="File not found")
    if target.stat().st_size > settings.max_file_bytes:
        raise HTTPException(status_code=413, detail="File is too large")
    text = target.read_text(encoding="utf-8", errors="replace")
    chunk_size = 50_000
    return {"path": str(target.relative_to(TEMP_ROOT)), "size": len(text.encode()), "chunks": [text[i:i + chunk_size] for i in range(0, len(text), chunk_size)], "user_id": user_id}


@app.post("/files/replace")
async def replace_file(payload: ReplaceInput, user_id: str = Depends(current_user)) -> dict[str, Any]:
    target = safe_path(payload.path)
    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=404, detail="File not found")
    if target.stat().st_size > settings.max_file_bytes:
        raise HTTPException(status_code=413, detail="File is too large")
    text = target.read_text(encoding="utf-8", errors="replace")
    count = text.count(payload.old)
    if count != payload.expected_replacements:
        raise HTTPException(status_code=409, detail=f"Expected {payload.expected_replacements} matches, found {count}")
    target.write_text(text.replace(payload.old, payload.new), encoding="utf-8")
    return {"ok": True, "replacements": count, "path": str(target.relative_to(TEMP_ROOT)), "user_id": user_id}


@app.post("/browse")
async def browse(payload: BrowseInput, _: str = Depends(current_user)) -> dict[str, Any]:
    # Browser is launched only on demand and always closed in finally.
    try:
        from playwright.async_api import async_playwright
    except ImportError as exc:
        raise HTTPException(status_code=503, detail="Playwright is not installed") from exc
    async with async_playwright() as playwright:
        browser = await playwright.chromium.launch(headless=True, args=["--no-sandbox"])
        try:
            page = await browser.new_page()
            await page.goto(payload.url, wait_until="domcontentloaded", timeout=30_000)
            return {"url": page.url, "title": await page.title(), "text": (await page.locator("body").inner_text())[:100_000]}
        finally:
            await browser.close()


@app.post("/maintenance")
async def manual_maintenance(_: str = Depends(current_user)) -> dict[str, Any]:
    return await maintenance()


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=settings.port)
