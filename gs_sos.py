"""Resident-submitted SOS intake and responder acknowledgement.

This is a supplementary reporting channel, NOT an official emergency service.
Twilio HTTP acceptance is recorded as provider_accepted, never as delivered.
"""
from __future__ import annotations
import re
import gs_core

PHONE = re.compile(r"^\+[1-9]\d{7,14}$")

SCHEMA = """
CREATE TABLE IF NOT EXISTS gs_sos (
 id INTEGER PRIMARY KEY AUTOINCREMENT,
 created_at TEXT NOT NULL,
 name TEXT NOT NULL,
 contact TEXT NOT NULL,
 location TEXT NOT NULL,
 category TEXT NOT NULL,
 details TEXT NOT NULL,
 dispatch_status TEXT NOT NULL,
 recipients_total INTEGER NOT NULL DEFAULT 0,
 provider_accepted INTEGER NOT NULL DEFAULT 0,
 ack_at TEXT,
 ack_by TEXT
);
CREATE INDEX IF NOT EXISTS ix_gs_sos_created ON gs_sos(id DESC);
"""

def init(con):
    con.executescript(SCHEMA)
    con.commit()

def _clean(value, field, limit, required=True):
    if not isinstance(value, str):
        value = ""
    value = " ".join(value.strip().split())
    if required and not value:
        raise ValueError(field + " is required")
    if len(value) > limit:
        raise ValueError(field + " is too long (max " + str(limit) + " characters)")
    return value

def submit(con, payload, sender):
    name = _clean(payload.get("name"), "Name", 80)
    contact = _clean(payload.get("contact"), "Contact number", 20)
    if not PHONE.fullmatch(contact):
        raise ValueError("Contact number must include country code, e.g. +919876543210")
    location = _clean(payload.get("location"), "Location", 240)
    category = _clean(payload.get("category"), "Emergency type", 40)
    details = _clean(payload.get("details"), "Details", 700)
    ts = gs_core.now_iso()
    cur = con.execute("INSERT INTO gs_sos(created_at,name,contact,location,category,details,dispatch_status) VALUES(?,?,?,?,?,?,?)",
                      (ts, name, contact, location, category, details, "recorded_pending_dispatch"))
    sid = cur.lastrowid
    recipients = con.execute("SELECT channel,phone FROM gs_recipients WHERE active=1 AND consent_at IS NOT NULL").fetchall()
    accepted = 0
    status = "recorded_no_live_dispatch"
    if sender.mode == "live" and recipients:
        body = (f"GRAMSURAKSHA SOS #{sid}: {category}. Location: {location}. From: {name} ({contact}). "
                f"Details: {details}. Call the sender to verify. This is a community report, not an official alert.")[:600]
        for r in recipients:
            try:
                result = sender.send(r["channel"], r["phone"], body)
                if result.get("ok") and not result.get("dry_run"):
                    accepted += 1
            except Exception:
                pass
        status = "provider_accepted" if accepted else "recorded_dispatch_failed"
    elif sender.mode == "live":
        status = "recorded_no_recipients"
    con.execute("UPDATE gs_sos SET dispatch_status=?,recipients_total=?,provider_accepted=? WHERE id=?",
                (status, len(recipients), accepted, sid))
    con.commit()
    return {"ok": True, "sos_id": sid, "created_at": ts, "dispatch_status": status,
            "recipients_total": len(recipients), "provider_accepted": accepted,
            "message": ("Request recorded. The notification provider accepted the message submission; this does not confirm delivery or responder acknowledgement."
                        if accepted else "Request recorded, but no live responder notification was confirmed. Contact local emergency services directly.")}

def list_recent(con, limit=50):
    limit = max(1, min(int(limit), 100))
    rows = con.execute("SELECT id,created_at,name,contact,location,category,details,dispatch_status,recipients_total,provider_accepted,ack_at,ack_by FROM gs_sos ORDER BY id DESC LIMIT ?", (limit,)).fetchall()
    return [dict(r) for r in rows]

def acknowledge(con, sos_id, actor):
    actor = _clean(actor, "Responder name", 80)
    row = con.execute("SELECT id,ack_at FROM gs_sos WHERE id=?", (sos_id,)).fetchone()
    if not row:
        raise ValueError("SOS request not found")
    if row["ack_at"]:
        return {"ok": True, "already_acknowledged": True}
    ts = gs_core.now_iso()
    con.execute("UPDATE gs_sos SET ack_at=?,ack_by=? WHERE id=?", (ts, actor, sos_id))
    con.commit()
    return {"ok": True, "ack_at": ts, "ack_by": actor}
