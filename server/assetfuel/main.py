"""FastAPI application. Run with: uvicorn assetfuel.main:create_app --factory --host 0.0.0.0 --port 8080"""
from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.responses import FileResponse
from fastapi.middleware.cors import CORSMiddleware

from . import __version__, bclink
from .api import admin, auth, sensor, tablet
from .config import settings
from .db import create_all, init_engine, session
from .jobs import Runner

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")


def create_app(database_url: str | None = None, run_jobs: bool | None = None) -> FastAPI:
    init_engine(database_url or settings.database_url)
    create_all()
    jobs = settings.run_jobs if run_jobs is None else run_jobs

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        runner = Runner() if jobs else None
        if runner:
            runner.start()
        yield
        if runner:
            runner.stop()

    app = FastAPI(title="Asset Fuel", version=__version__, lifespan=lifespan)
    if settings.cors_origins:
        app.add_middleware(CORSMiddleware, allow_origins=settings.cors_origins, allow_credentials=False,
                           allow_methods=["GET", "POST", "PUT", "PATCH"], allow_headers=["Authorization", "Content-Type"])
    app.include_router(auth.router)
    app.include_router(admin.router)
    app.include_router(tablet.router)
    app.include_router(sensor.router)

    @app.get("/api/v1/health")
    def health():
        with session() as db:
            link = bclink.load(db).enabled
        return {"ok": True, "version": __version__, "bc_enabled": link}

    if settings.admin_dir and Path(settings.admin_dir, "index.html").is_file():
        root = Path(settings.admin_dir).resolve()

        @app.get("/{path:path}", include_in_schema=False)
        def admin_app(path: str):
            # Files of the built admin app; any other path is a page of the app (client-side routing).
            if path.startswith("api/"):
                raise HTTPException(404, "Not found")
            target = (root / path).resolve()
            if path and target.is_file() and target.is_relative_to(root):
                return FileResponse(target)
            return FileResponse(root / "index.html")

    return app

