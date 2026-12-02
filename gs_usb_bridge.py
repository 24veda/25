
"""
GRAMSURAKSHA - Arduino Uno USB Serial Bridge
Version: 1.0

Hardware:
    Arduino Uno R3
    Water-level sensor -> A0
    Soil-moisture sensor -> A1

Communication:
    USB Serial COM5
    Baud rate: 9600

Backend:
    https://two5-3gf8.onrender.com/api/ingest

DHT11 removed.
Temperature and humidity are not sent by this bridge.
"""

import os
import sys
import json
import time
import logging

import serial
import requests
from serial.tools import list_ports


# =====================================================
# CONFIGURATION
# =====================================================

SERIAL_PORT = os.getenv("GS_SERIAL_PORT", "COM5")
BAUD_RATE = int(os.getenv("GS_BAUD_RATE", "9600"))

DEVICE_ID = os.getenv("GS_DEVICE_ID", "GS-UNO-001")
DEVICE_TOKEN = os.getenv("GS_DEVICE_TOKEN", "").strip()

API_URL = os.getenv(
    "GS_INGEST_URL",
    "https://two5-3gf8.onrender.com/api/ingest"
).strip()

READ_TIMEOUT = 2
RECONNECT_DELAY = 5
POST_TIMEOUT = 20

MAX_SENSOR_VALUE = 1023


# =====================================================
# LOGGING
# =====================================================

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)s | %(message)s"
)

log = logging.info


# =====================================================
# CONFIGURATION VALIDATION
# =====================================================

def validate_config():

    if not DEVICE_ID:
        raise ValueError("GS_DEVICE_ID is missing.")

    if len(DEVICE_TOKEN) < 16:
        raise ValueError(
            "GS_DEVICE_TOKEN is missing or too short. "
            "Use the same token configured on Render."
        )

    if not API_URL.startswith(("https://", "http://")):
        raise ValueError("Invalid backend URL.")

    log("Device ID: %s", DEVICE_ID)
    log("Serial port: %s", SERIAL_PORT)
    log("Baud rate: %s", BAUD_RATE)
    log("Backend: %s", API_URL)


# =====================================================
# SERIAL PORT DISCOVERY
# =====================================================

def show_ports():

    log("Available serial ports:")

    ports = list_ports.comports()

    if not ports:
        log("No serial devices detected.")

    for port in ports:
        log("%s - %s", port.device, port.description)


# =====================================================
# CONNECT TO ARDUINO UNO
# =====================================================

def connect_arduino():

    while True:

        try:

            log("Connecting to Arduino on %s...", SERIAL_PORT)

            connection = serial.Serial(
                port=SERIAL_PORT,
                baudrate=BAUD_RATE,
                timeout=READ_TIMEOUT
            )

            # Arduino Uno may reset when serial opens.
            time.sleep(2)

            connection.reset_input_buffer()

            log("Arduino USB connection established.")

            return connection

        except serial.SerialException as error:

            log("USB connection failed: %s", error)

            show_ports()

            time.sleep(RECONNECT_DELAY)


# =====================================================
# PARSE AND VALIDATE ARDUINO JSON
# =====================================================

def parse_sensor_data(raw_line):

    try:

        data = json.loads(raw_line)

        if not isinstance(data, dict):
            log("Rejected: JSON must be an object.")
            return None

        if data.get("device_id") != DEVICE_ID:
            log("Rejected: unexpected device ID.")
            return None

        if data.get("valid") is not True:
            log("Rejected: sensor data marked invalid.")
            return None

        required_fields = [
            "sequence",
            "water_raw",
            "soil_raw"
        ]

        for field in required_fields:

            value = data.get(field)

            if isinstance(value, bool) or not isinstance(value, int):
                log("Rejected: invalid field %s", field)
                return None

        if not 0 <= data["water_raw"] <= MAX_SENSOR_VALUE:
            log("Rejected: water reading outside ADC range.")
            return None

        if not 0 <= data["soil_raw"] <= MAX_SENSOR_VALUE:
            log("Rejected: soil reading outside ADC range.")
            return None

        if data["sequence"] < 0:
            log("Rejected: invalid sequence number.")
            return None

        # Only forward the actual sensor fields.
        return {
            "device_id": DEVICE_ID,
            "sequence": data["sequence"],
            "water_raw": data["water_raw"],
            "soil_raw": data["soil_raw"],
            "valid": True,
            "source": "hardware"
        }

    except json.JSONDecodeError:

        log("Invalid JSON received: %s", raw_line[:150])

        return None


# =====================================================
# SEND SENSOR DATA TO GRAMSURAKSHA
# =====================================================

def send_to_backend(data):

    headers = {
        "Content-Type": "application/json",
        "X-Device-ID": DEVICE_ID,
        "X-Device-Token": DEVICE_TOKEN
    }

    try:

        response = requests.post(
            API_URL,
            json=data,
            headers=headers,
            timeout=POST_TIMEOUT
        )

        if response.status_code in (200, 201):

            log("SUCCESS: Backend accepted sensor reading.")

            log(
                "Sequence: %s | Water: %s | Soil: %s",
                data["sequence"],
                data["water_raw"],
                data["soil_raw"]
            )

            return True

        log(
            "BACKEND REJECTED: HTTP %s | %s",
            response.status_code,
            response.text[:500]
        )

        return False

    except requests.RequestException as error:

        log("Backend connection error: %s", error)

        return False


# =====================================================
# MAIN USB BRIDGE LOOP
# =====================================================

def run_bridge():

    validate_config()

    log("========================================")
    log("GRAMSURAKSHA USB BRIDGE STARTED")
    log("DHT11: REMOVED")
    log("Water sensor: A0")
    log("Soil sensor: A1")
    log("========================================")

    while True:

        connection = connect_arduino()

        try:

            while True:

                raw = connection.readline()

                if not raw:
                    continue

                line = raw.decode(
                    "utf-8",
                    errors="replace"
                ).strip()

                if not line:
                    continue

                log("ARDUINO DATA: %s", line)

                data = parse_sensor_data(line)

                if data is None:
                    continue

                send_to_backend(data)

        except (serial.SerialException, OSError) as error:

            log("Arduino disconnected: %s", error)

        finally:

            try:
                if connection.is_open:
                    connection.close()

            except Exception:
                pass

        log("Reconnecting in %s seconds...", RECONNECT_DELAY)

        time.sleep(RECONNECT_DELAY)


# =====================================================
# ENTRY POINT
# =====================================================

if __name__ == "__main__":

    try:

        run_bridge()

    except KeyboardInterrupt:

        log("GRAMSURAKSHA USB bridge stopped.")

    except Exception as error:

        logging.exception("Fatal bridge error: %s", error)
        sys.exit(1)
