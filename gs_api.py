"""gs_api.py - thin FastAPI layer over gs_core / gs_alerts.

Run:  uvicorn gs_api:app --host 0.0.0.0 --port 8000
Serves the website (static/index.html) and the JSON API from ONE origin, so the page needs no CORS.
Set GS_ADMIN_TOKEN (required for admin routes) and see .env.gs.example.
"""
from __future__ import annotations
import asyncio, hmac, os
from typing import Optional
from contextlib import asynccontextmanager
from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
import json
import gs_core, gs_alerts, gs_ai, gs_features
gs_core.load_env()   # .env.gs / .env beside this file (real environment variables win)

HERE = os.path.dirname(os.path.abspath(__file__))
STATIC = os.path.join(HERE, "static")
INTERVAL = int(os.environ.get("GS_ALERT_INTERVAL", "30"))
READINGS_ENABLED = os.environ.get("GS_READINGS_ENABLED", "false").lower() in ("1", "true", "yes", "on")
READINGS_INTERVAL = max(2, int(os.environ.get("GS_READINGS_INTERVAL", "5")))
READINGS_DEVICE_ID = os.environ.get("GS_READINGS_DEVICE_ID", "GS-SIM-001")

def db():
    con=gs_core.connect()
    gs_features.init(con)
    return con

def admin(token):
    want = os.environ.get("GS_ADMIN_TOKEN")
    if not want: raise HTTPException(503, "GS_ADMIN_TOKEN is not set on the server")
    if not token or not hmac.compare_digest(token, want): raise HTTPException(401, "bad admin token")

async def alert_loop():
    sender = gs_alerts.make_sender()
    while True:
        try:
            con = db()
            try: await asyncio.get_running_loop().run_in_executor(None, gs_alerts.run_cycle, con, sender)
            finally: con.close()
        except Exception as e:  # keep the loop alive
            print("alert cycle failed:", type(e).__name__)
        await asyncio.sleep(INTERVAL)

async def readings_loop():
    sequence = 0
    step = 0
    print("GRAMSURAKSHA readings loop started")
    while True:
        con = None
        try:
            sequence += 1
            step += 1
            con = db()
            rid, ts = gs_core.insert_generated_reading(
                con, device_id=READINGS_DEVICE_ID, sequence=sequence, step=step
            )
            print(f"[READINGS] id={rid} device={READINGS_DEVICE_ID} sequence={sequence} time={ts}")
        except Exception as e:
            print("readings loop error:", type(e).__name__, str(e))
        finally:
            if con is not None:
                con.close()
        await asyncio.sleep(READINGS_INTERVAL)


@asynccontextmanager
async def lifespan(app):
    c0 = db()
    try: gs_core.bootstrap_device(c0)
    except ValueError as e: print("device bootstrap skipped:", e)
    finally: c0.close()
    tasks = [asyncio.create_task(alert_loop())]
    if READINGS_ENABLED:
        tasks.append(asyncio.create_task(readings_loop()))
        print("GRAMSURAKSHA readings: ENABLED")
    else:
        print("GRAMSURAKSHA readings: DISABLED")
    try:
        yield
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)

app = FastAPI(title="GRAMSURAKSHA API", version="4.0", lifespan=lifespan)

@app.exception_handler(json.JSONDecodeError)
async def bad_json(request, exc):
    return JSONResponse({"detail": "body must be JSON"}, status_code=400)

@app.get("/api/health")
def health():
    return {"service": "gramsuraksha", "version": "4.0", "time": gs_core.now_iso(),
            "alerts_mode": gs_alerts.make_sender().mode}
