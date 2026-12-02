# Deployment guide

The repository Render configuration starts `gs_stdlib_server.py`. Set secrets in Render Environment, not in source files:
- `GS_ADMIN_TOKEN` — strong private admin token.
- `GS_DEVICE_ID` — registered Arduino device ID.
- `GS_DEVICE_TOKEN` — device token (at least 16 characters).
- `GS_DB` — optional database path; configure a persistent disk/path if the host plan supports it.
- `GROQ_API_KEY` — optional AI integration key.
- `GS_ALERTS_ENABLED` — leave disabled until recipients consent and provider credentials are configured.

After deployment, check `/api/health`, register or bootstrap the device, configure its calibration from measured raw values, and connect the PC USB bridge to the deployed HTTPS URL.

A local filesystem database may be ephemeral on hosted free services. Configure durable storage before relying on persisted records across redeploys.

## Resident SOS reporting (v4.1)
The public form posts to `POST /api/sos`; it stores a report and only attempts SMS/WhatsApp when `GS_ALERTS_ENABLED=1` and valid Twilio credentials plus consented active recipients are configured. Set these Render environment variables: `GS_ALERTS_ENABLED=1`, `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, and at least one of `TWILIO_FROM_SMS` or `TWILIO_FROM_WHATSAPP`. Add recipients using the admin-only `POST /api/alerts/recipients` endpoint with `X-Admin-Token`, a valid E.164 number, and explicit `consent: true`. Twilio sender IDs/numbers must be approved for the selected channel and region.

Admin-only `GET /api/sos` lists reports; `POST /api/sos/{id}/ack` records responder acknowledgement (body: `{"ack_by":"Responder name"}`). The response state `provider_accepted` means Twilio accepted the API request, not that the handset received it or a responder saw it. Delivery receipts/status callbacks are not implemented in this release, so never label it “delivered” or “help dispatched”. Dry-run mode stores reports but does not send messages. This is not an official emergency service; the page directs users to India's 112 emergency number.


## Administrator / responder login (v4.2)
Set a strong random `GS_ADMIN_TOKEN` in Render Environment. Open `/login` and enter that key; the server issues an HttpOnly, SameSite=Strict session cookie valid for 12 hours. Do not put the token in HTML, JavaScript, GitHub, or a public document. Existing API clients may continue using the `X-Admin-Token` header. Sign out at the dashboard to clear the browser session.


## Homepage routing fix (v4.2.1)
The server now serves `/` from `static/index.html` or, if that file is absent, the project-root `index.html`. The `/login` route similarly falls back from `static/login.html` to the project-root `login.html`. This supports repositories that store the HTML files at the root without a `static/` directory.
