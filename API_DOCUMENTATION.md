# GRAMSURAKSHA API additions

All endpoints are served by the existing backend. Administrative writes require `X-Admin-Token`.

- `GET /api/locations` — proposed registry and device status. Coordinates and districts remain null unless verified and entered.
- `GET /api/calibration?device=DEVICE_ID` — saved settings.
- `PUT /api/calibration` (FastAPI) or `POST /api/calibration` (stdlib Render server) — admin-only; JSON `{ "device_id": "...", "settings": {"water":{"empty_raw":800,"full_raw":250,"max_depth_cm":30},"soil":{"dry_raw":800,"wet_raw":300},"dht11":{"temperature_offset_c":0,"humidity_offset_pct":0}}}`.
- `DELETE /api/calibration?device=DEVICE_ID` — admin-only reset (FastAPI server).
- `POST /api/locations/assign` — admin-only; JSON `{ "location_id": 1, "device_id": "..." }`.
- `POST /api/alerts/{alert_id}/ack` — admin-only acknowledgement.

The stdlib server also supports calibration reset through `POST /api/calibration/reset` with `{ "device_id": "..." }`.

## Resident SOS reporting (v4.1)

- `POST /api/sos` — public, rate-limited resident report. JSON fields: `name`, `contact` (E.164), `location`, `category`, `details`. It records the report even if dispatch is unavailable.
- `GET /api/sos?limit=50` — admin-only inbox; requires `X-Admin-Token`.
- `POST /api/sos/{sos_id}/ack` — admin-only acknowledgement; JSON `{ "ack_by": "Responder name" }`.
- `GET /api/health` includes `sos_endpoint` and `sos_dispatch_mode`.

Live dispatch requires `GS_ALERTS_ENABLED=1`, valid Twilio account credentials, an approved sender for the selected channel, and at least one consented active responder configured through `POST /api/alerts/recipients`. A `provider_accepted` result means Twilio accepted the API submission only; this release does not implement delivery-status callbacks. Never display it as delivered or as proof that help is on the way. Dry-run mode records SOS reports but does not send messages. This system is not an official emergency service.
