
"""
GRAMSURAKSHA - SENSOR SIMULATOR
--------------------------------
Simulates water and soil sensor readings.
Sends readings to the GRAMSURAKSHA Render server.

Arduino: Not required
COM port: Not required
DHT11: Disabled
Data source: Simulation
"""

import os
import json
import math
import time
import random
import urllib.request
import urllib.error


# ==========================================
# CONFIGURATION
# ==========================================

API_URL = os.getenv(
    "GS_API_URL",
    "https://two2-2wlm.onrender.com"
).rstrip("/")

DEVICE_ID = os.getenv(
    "GS_DEVICE_ID",
    "GS-UNO-001"
)

DEVICE_TOKEN = os.getenv(
    "GS_DEVICE_TOKEN",
    ""
).strip()

INTERVAL = 5


# ==========================================
# CHECK CONFIGURATION
# ==========================================

if not DEVICE_TOKEN:
    print("ERROR: GS_DEVICE_TOKEN is missing.")
    print("Set your device token before running.")
    raise SystemExit(1)


# ==========================================
# STARTUP
# ==========================================

print("\n")
print("=" * 50)
print("             GRAMSURAKSHA")
print("          SENSOR SIMULATOR")
print("=" * 50)
print("Device ID :", DEVICE_ID)
print("Server    :", API_URL)
print("Mode      : SIMULATION")
print("Arduino   : NOT REQUIRED")
print("COM Port  : NOT REQUIRED")
print("DHT11     : DISABLED")
print("=" * 50)


# ==========================================
# SIMULATED SENSOR VALUES
# ==========================================

sequence = 0
step = 0


def generate_readings():

    global sequence, step

    sequence += 1
    step += 1

    water_raw = int(
        480
        + 100 * math.sin(step / 8)
        + random.randint(-8, 8)
    )

    soil_raw = int(
        350
        + 65 * math.sin(step / 11)
        + random.randint(-6, 6)
    )

    # Keep simulated sensor values in a reasonable range.
    water_raw = max(0, min(1023, water_raw))
    soil_raw = max(0, min(1023, soil_raw))

    return {
        "device_id": DEVICE_ID,
        "sequence": sequence,
        "water_raw": water_raw,
        "soil_raw": soil_raw,
        "temperature_c": None,
        "humidity_pct": None,
        "valid": True,
        "source": "simulation"
    }


# ==========================================
# SEND DATA TO SERVER
# ==========================================

def send_readings(payload):

    url = API_URL + "/api/ingest"

    data = json.dumps(payload).encode("utf-8")

    request = urllib.request.Request(
        url,
        data=data,
        headers={
            "Content-Type": "application/json",
            "X-Device-Id": DEVICE_ID,
            "X-Device-Token": DEVICE_TOKEN
        },
        method="POST"
    )

    with urllib.request.urlopen(
        request,
        timeout=30
    ) as response:

        return response.status


# ==========================================
# MAIN SIMULATOR
# ==========================================

def main():

    print("\nStarting simulated sensor data...\n")

    while True:

        readings = generate_readings()

        try:

            status = send_readings(readings)

            print(
                "[SIMULATION] "
                f"Sequence: {readings['sequence']} | "
                f"Water: {readings['water_raw']} | "
                f"Soil: {readings['soil_raw']} | "
                f"HTTP: {status}"
            )

        except urllib.error.HTTPError as error:

            print("SERVER ERROR:", error.code)

            try:
                print(error.read().decode("utf-8"))
            except Exception:
                pass

        except urllib.error.URLError as error:

            print("CONNECTION ERROR:", error.reason)

        except Exception as error:

            print("ERROR:", error)

        time.sleep(INTERVAL)


# ==========================================
# RUN
# ==========================================

if __name__ == "__main__":

    try:
        main()

    except KeyboardInterrupt:
        print("\nGRAMSURAKSHA simulator stopped.")
