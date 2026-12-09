"""FastAPI application. Run with: uvicorn assetfuel.main:create_app --factory --host 0.0.0.0 --port 8080"""
from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from . import __version__
from .api import admin, auth, sensor, station, tablet
from .config import settings
from .db import create_all, init_engine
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
    app.include_router(station.router)
    app.include_router(sensor.router)

    @app.get("/api/v1/health")
    def health():
        return {"ok": True, "version": __version__, "bc_enabled": settings.bc_enabled}

    return app

