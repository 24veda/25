"""gs_core.py - dependency-free backend logic for GRAMSURAKSHA (stdlib only).

Separate SQLite file (default data/gramsuraksha.db): your original DISASTERMATRIX
database is never written to. `legacy_import` can COPY rows out of it read-only.
"""
from __future__ import annotations
import hashlib, hmac, json, math, os, random, secrets, sqlite3, time, urllib.parse, urllib.request
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_DB = os.path.join(HERE, "data", "gramsuraksha.db")  # always beside the code, whatever folder you start the server from

def load_env(paths=None, env=os.environ):
    """Read KEY=VALUE lines from .env.gs / .env (beside this file, then the current folder) into the environment.
    Real environment variables always win. Entry points (server, CLI, bridge) call this; tests do not."""
    loaded, seen = [], set()
    for p in (paths or [os.path.join(HERE, ".env.gs"), os.path.join(HERE, ".env"), ".env.gs", ".env"]):
        if os.path.abspath(p) in seen: continue
        seen.add(os.path.abspath(p))
        try:
            with open(p, encoding="utf-8-sig") as fh: lines = fh.read().splitlines()
        except OSError: continue
        for ln in lines:
            ln = ln.strip()
            if not ln or ln.startswith("#") or "=" not in ln: continue
            k, v = ln.split("=", 1); k = k.strip(); v = v.strip()
            if k.startswith("export "): k = k[7:].strip()
            if len(v) >= 2 and v[0] == v[-1] and v[0] in "\"'": v = v[1:-1]
            elif " #" in v: v = v.split(" #", 1)[0].strip()
            if k and v and k not in env: env[k] = v
        loaded.append(p)
    return loaded
CITIES = {  # rounded city-centre coordinates
    "chennai": (13.0827, 80.2707), "trichy": (10.7905, 78.7047),
    "pondy": (11.9416, 79.8083), "thiruvarur": (10.773, 79.637)}
SOURCES = ("hardware", "manual", "simulation")
try:  # keep one rule set with arduino_lab.py when it sits beside this file
    from arduino_lab import FIELD_RULES
except Exception:  # pragma: no cover
    FIELD_RULES = {"water_level_cm": (0, 400, True), "distance_cm": (2, 400, True),
                   "soil_moisture_pct": (0, 100, True), "water_sensor": (0, 1, True),
                   "pump_status": (0, 1, True), "buzzer_status": (0, 1, True),
                   "temperature_c": (0, 50, False), "humidity_pct": (0, 100, False),
                   "water_raw": (0, 1023, True), "soil_raw": (0, 1023, True), "raw_temperature_c": (-20, 80, False), "raw_humidity_pct": (0, 100, False),
                   "sequence": (0, 2147483647, True), "mq7_raw": (0, 65535, True)}
FIELD_RULES.update({"water_raw": (0,1023,True), "soil_raw": (0,1023,True),
                    "sequence": (0,2147483647,True), "raw_temperature_c": (-20,80,False),
                    "raw_humidity_pct": (0,100,False)})
COLS = ["water_level_cm", "distance_cm", "soil_moisture_pct", "water_sensor",
        "temperature_c", "humidity_pct", "mq7_raw", "water_raw", "soil_raw", "sequence", "raw_temperature_c", "raw_humidity_pct"]

def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")

SCHEMA = """
CREATE TABLE IF NOT EXISTS gs_devices(id TEXT PRIMARY KEY, name TEXT, kind TEXT, city TEXT,
  token_hash TEXT NOT NULL, created_at TEXT, last_seen TEXT);
CREATE TABLE IF NOT EXISTS gs_readings(id INTEGER PRIMARY KEY AUTOINCREMENT, device_id TEXT NOT NULL,
  ts TEXT NOT NULL, source TEXT NOT NULL, water_level_cm REAL, distance_cm REAL, soil_moisture_pct REAL,
  water_sensor INTEGER, temperature_c REAL, humidity_pct REAL, mq7_raw REAL, valid INTEGER,
  water_raw REAL, soil_raw REAL, sequence INTEGER, raw_temperature_c REAL, raw_humidity_pct REAL);
CREATE INDEX IF NOT EXISTS ix_gs_r ON gs_readings(device_id, ts);
CREATE TABLE IF NOT EXISTS gs_recipients(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT,
  channel TEXT CHECK(channel IN('sms','whatsapp')), phone TEXT, consent_at TEXT NOT NULL,
  active INTEGER DEFAULT 1, UNIQUE(channel, phone));
CREATE TABLE IF NOT EXISTS gs_alerts(id INTEGER PRIMARY KEY AUTOINCREMENT, ts TEXT, device_id TEXT,
  level TEXT, message TEXT, sent INTEGER, detail TEXT);
CREATE TABLE IF NOT EXISTS gs_state(k TEXT PRIMARY KEY, v TEXT);
CREATE TABLE IF NOT EXISTS gs_chat(id INTEGER PRIMARY KEY AUTOINCREMENT, session TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, ts TEXT);
CREATE INDEX IF NOT EXISTS ix_gs_chat ON gs_chat(session, id);
"""

def connect(path: str | None = None) -> sqlite3.Connection:
    path = path or os.environ.get("GS_DB") or DEFAULT_DB
    if path != ":memory:":
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    con = sqlite3.connect(path)
    con.row_factory = sqlite3.Row
    con.executescript(SCHEMA)  # CREATE IF NOT EXISTS only: additive, never destructive
    existing={r[1] for r in con.execute("PRAGMA table_info(gs_readings)")}
    for name,typ in (("water_raw","REAL"),("soil_raw","REAL"),("sequence","INTEGER"),("raw_temperature_c","REAL"),("raw_humidity_pct","REAL")):
        if name not in existing: con.execute("ALTER TABLE gs_readings ADD COLUMN %s %s"%(name,typ))
    con.commit()
    return con

def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()

def register_device(con, device_id, name="", kind="arduino-uno", city=""):
    """Returns the device token ONCE; only its hash is stored."""
    if not device_id or not all(c.isalnum() or c in "-_" for c in device_id):
        raise ValueError("device id must be letters, digits, - or _")
    token = secrets.token_urlsafe(32)
    con.execute("INSERT INTO gs_devices(id,name,kind,city,token_hash,created_at) VALUES(?,?,?,?,?,?)",
                (device_id, name, kind, city, _hash(token), now_iso()))
    con.commit()
