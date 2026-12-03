
"""
GRAMSURAKSHA USB Serial Bridge
Arduino Uno R3 | USB Serial | 9600 baud
"""

import os
import sys
import json
import time
import argparse
import logging

import serial
import requests
from serial.tools import list_ports

# Load project environment settings when available.
try:
    import gs_core
    gs_core.load_env()
except Exception:
    pass


# --------------------------------------------------
# CONFIGURATION
# --------------------------------------------------

DEVICE_ID_DEFAULT = os.getenv("GS_DEVICE_ID", "GS-UNO-001")
TOKEN_DEFAULT = os.getenv("GS_DEVICE_TOKEN", "")

PORT_DEFAULT = os.getenv(
    "GS_COM_PORT",
    os.getenv("GS_SERIAL_PORT", "COM5")
)

BAUD_DEFAULT = int(os.getenv("GS_BAUD_RATE", "9600"))

API_DEFAULT = os.getenv(
    "GS_API_URL",
    os.getenv(
        "GS_INGEST_URL",
        "https://two2-2wlm.onrender.com"
    )
)


# --------------------------------------------------
# LOGGING
# --------------------------------------------------

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)s | %(message)s"
)

log = logging.info


# --------------------------------------------------
# API URL
# --------------------------------------------------

def normalize_api(value):
    value = value.strip().rstrip("/")

    if not value:
        raise ValueError("Backend URL is missing.")

    if "://" not in value:
        value = "https://" + value

    if value.endswith("/api/ingest"):
        return value

    return value + "/api/ingest"


# --------------------------------------------------
# SERIAL PORT DISCOVERY
# --------------------------------------------------

def show_ports():
    ports = list(list_ports.comports())

    log("Available serial ports:")

    if not ports:
        log("No serial ports detected.")
        return

    for port in ports:
        log("%s | %s", port.device, port.description)


# --------------------------------------------------
# VALIDATE SETTINGS
# --------------------------------------------------

def validate_config(args):

    if not args.device:
        raise ValueError("Device ID is missing.")

    if len(args.token) < 16:
        raise ValueError(
            "Device token is missing or too short. "
            "Use the registered device token from GRAMSURAKSHA."
        )

    if not args.port:
        raise ValueError("Arduino COM port is missing.")

    if args.baud <= 0:
        raise ValueError("Invalid baud rate.")

    args.api = normalize_api(args.api)

    log("Device ID: %s", args.device)
    log("Serial port: %s", args.port)
    log("Baud rate: %s", args.baud)
    log("Backend: %s", args.api)


# --------------------------------------------------
# CONNECT TO ARDUINO
# --------------------------------------------------

def connect_arduino(port, baud):

    while True:
        try:
            log("Connecting to Arduino on %s...", port)

            connection = serial.Serial(
                port=port,
                baudrate=baud,
                timeout=3
            )

            # Arduino Uno resets when serial opens.
            time.sleep(2)
            connection.reset_input_buffer()

            log("Arduino USB connection established.")

            return connection

        except (serial.SerialException, OSError) as error:

            log("USB connection failed: %s", error)
            show_ports()

            time.sleep(5)


# --------------------------------------------------
# VALIDATE ARDUINO JSON
# --------------------------------------------------

def parse_sensor_data(raw_line, device_id):

    try:
        data = json.loads(raw_line)

        if not isinstance(data, dict):
            return None

        if data.get("device_id") != device_id:
            log("Rejected: unexpected device ID.")
            return None

        if data.get("valid") is not True:
            log("Rejected: invalid sensor reading.")
            return None

        sequence = data.get("sequence")
        water = data.get("water_raw")
        soil = data.get("soil_raw")

        if isinstance(sequence, bool) or not isinstance(sequence, int):
            return None

        if sequence < 0:
            return None

        # The backend requires valid raw water and soil values.
        for name, value in (
            ("water_raw", water),
            ("soil_raw", soil)
        ):
            if isinstance(value, bool) or not isinstance(value, int):
                log("Rejected: invalid %s", name)
                return None

            if not 0 <= value <= 1023:
                log("Rejected: %s outside ADC range", name)
                return None

        result = {
            "device_id": device_id,
            "sequence": sequence,
            "water_raw": water,
            "soil_raw": soil,
            "valid": True
        }

        # Preserve DHT11 readings whenever available.
        temperature = data.get("temperature_c")
        humidity = data.get("humidity_pct")

        if (
            isinstance(temperature, (int, float))
            and not isinstance(temperature, bool)
            and -10 <= temperature <= 60
        ):
            result["temperature_c"] = float(temperature)

        if (
            isinstance(humidity, (int, float))
            and not isinstance(humidity, bool)
            and 0 <= humidity <= 100
        ):
            result["humidity_pct"] = float(humidity)

        return result

    except (json.JSONDecodeError, TypeError, ValueError):
        log("Invalid Arduino JSON received.")
        return None


# --------------------------------------------------
# SEND TO GRAMSURAKSHA
# --------------------------------------------------

def send_to_backend(data, args):

    headers = {
        "Content-Type": "application/json",
        "X-Device-Id": args.device,
        "X-Device-Token": args.token
    }

    try:
        response = requests.post(
            args.api,
            json=data,
            headers=headers,
            timeout=30
        )

        if response.status_code in (200, 201):

            log("SUCCESS: Reading accepted.")

            log(
                "Sequence=%s Water=%s Soil=%s Temp=%s Humidity=%s",
                data["sequence"],
                data["water_raw"],
                data["soil_raw"],
                data.get("temperature_c", "Unavailable"),
                data.get("humidity_pct", "Unavailable")
            )

            return True

        log(
            "BACKEND ERROR: HTTP %s | %s",
            response.status_code,
            response.text[:400]
        )

        return False

    except requests.RequestException as error:

        log("Backend connection failed: %s", error)
        return False


# --------------------------------------------------
# MAIN USB BRIDGE
# --------------------------------------------------

def run_bridge(args):

    validate_config(args)

    log("======================================")
    log("GRAMSURAKSHA USB BRIDGE")
    log("Arduino Uno R3")
    log("Water sensor: A0")
    log("Soil sensor: A1")
    log("DHT11: D4")
    log("HC-05: NOT USED")
    log("======================================")

    while True:

        connection = connect_arduino(
            args.port,
            args.baud
        )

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

                log("ARDUINO: %s", line)

                data = parse_sensor_data(
                    line,
                    args.device
                )

                if data is None:
                    continue

                send_to_backend(data, args)

        except (serial.SerialException, OSError) as error:

            log("Arduino disconnected: %s", error)

        finally:

            try:
                if connection.is_open:
                    connection.close()
            except Exception:
                pass

        log("Reconnecting in 5 seconds...")
        time.sleep(5)


# --------------------------------------------------
# ENTRY POINT
# --------------------------------------------------

if __name__ == "__main__":

    parser = argparse.ArgumentParser(
        description="GRAMSURAKSHA Arduino USB Bridge"
    )

    parser.add_argument(
        "--port",
        default=PORT_DEFAULT
    )

    parser.add_argument(
        "--baud",
        type=int,
        default=BAUD_DEFAULT
    )

    parser.add_argument(
        "--device",
        default=DEVICE_ID_DEFAULT
    )

    parser.add_argument(
        "--token",
        default=TOKEN_DEFAULT
    )

    parser.add_argument(
        "--api",
        default=API_DEFAULT
    )

    args = parser.parse_args()

    try:
        run_bridge(args)

    except KeyboardInterrupt:
        log("GRAMSURAKSHA bridge stopped.")

    except Exception as error:
        logging.exception("Bridge error: %s", error)
        sys.exit(1)
