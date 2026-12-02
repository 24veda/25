
"""
GRAMSURAKSHA - Arduino Uno USB Serial Bridge
Bluetooth removed.
Reads JSON from Arduino and forwards sensor data to backend.
"""

import os
import sys
import json
import time
import logging

import serial
import requests
from serial.tools import list_ports


# ---------------- CONFIGURATION ----------------

SERIAL_PORT = os.getenv("GS_SERIAL_PORT", "COM5")
BAUD_RATE = int(os.getenv("GS_BAUD_RATE", "9600"))

API_URL = os.getenv("GS_INGEST_URL", "").strip()
DEVICE_ID = os.getenv("GS_DEVICE_ID", "GS-UNO-001")
DEVICE_TOKEN = os.getenv("GS_DEVICE_TOKEN", "").strip()

# Configure this to match the authentication expected by your backend.
AUTH_HEADER = os.getenv("GS_AUTH_HEADER", "X-Device-Token")

READ_TIMEOUT = 2
RECONNECT_DELAY = 5
POST_TIMEOUT = 10

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)s | %(message)s"
)


# ---------------- VALIDATION ----------------

def validate_config():
    if not API_URL:
        logging.error("Set GS_INGEST_URL to your backend's actual sensor-ingestion endpoint.")
        sys.exit(1)

    if not API_URL.startswith(("http://", "https://")):
        logging.error("GS_INGEST_URL must be an HTTP or HTTPS URL.")
        sys.exit(1)


# ---------------- SERIAL PORT ----------------

def show_ports():
    logging.info("Available serial ports:")

    for port in list_ports.comports():
        logging.info("%s - %s", port.device, port.description)


def connect_serial():
    while True:
        try:
            logging.info("Connecting to Arduino on %s...", SERIAL_PORT)

            connection = serial.Serial(
                port=SERIAL_PORT,
                baudrate=BAUD_RATE,
                timeout=READ_TIMEOUT
            )

            time.sleep(2)
            connection.reset_input_buffer()

            logging.info("Arduino USB serial connected.")
            return connection

        except serial.SerialException as error:
            logging.error("Serial connection failed: %s", error)
            show_ports()
            time.sleep(RECONNECT_DELAY)


# ---------------- JSON VALIDATION ----------------

def parse_sensor_data(line):
    try:
        data = json.loads(line)

        if not isinstance(data, dict):
            return None

        if data.get("device_id") != DEVICE_ID:
            logging.warning("Ignoring unexpected device ID.")
            return None

        if data.get("valid") is not True:
            logging.warning("Ignoring invalid sensor reading.")
            return None

        for field in ("water_raw", "soil_raw", "sequence"):
            value = data.get(field)

            if isinstance(value, bool) or not isinstance(value, int):
                logging.warning("Invalid field: %s", field)
                return None

        if not (0 <= data["water_raw"] <= 1023):
            logging.warning("Water sensor value out of range.")
            return None

        if not (0 <= data["soil_raw"] <= 1023):
            logging.warning("Soil sensor value out of range.")
            return None

        return data

    except (json.JSONDecodeError, TypeError):
        logging.warning("Received invalid JSON: %s", line[:150])
        return None


# ---------------- BACKEND ----------------

def send_to_backend(data):
    headers = {
        "Content-Type": "application/json"
    }

    if DEVICE_TOKEN:
        headers[AUTH_HEADER] = DEVICE_TOKEN

    try:
        response = requests.post(
            API_URL,
            json=data,
            headers=headers,
            timeout=POST_TIMEOUT
        )

        if response.ok:
            logging.info(
                "Backend accepted reading | Water: %s | Soil: %s | Sequence: %s",
                data["water_raw"],
                data["soil_raw"],
                data["sequence"]
            )
            return True

        logging.error(
            "Backend rejected reading: HTTP %s | %s",
            response.status_code,
            response.text[:300]
        )
        return False

    except requests.RequestException as error:
        logging.error("Backend connection failed: %s", error)
        return False


# ---------------- MAIN LOOP ----------------

def main():
    validate_config()

    logging.info("GRAMSURAKSHA USB bridge starting.")
    logging.info("Device: %s", DEVICE_ID)
    logging.info("Backend: %s", API_URL)

    while True:
        connection = connect_serial()

        try:
            while True:
                raw_line = connection.readline()

                if not raw_line:
                    continue

                line = raw_line.decode(
                    "utf-8",
                    errors="replace"
                ).strip()

                if not line:
                    continue

                logging.info("Arduino: %s", line)

                data = parse_sensor_data(line)

                if data is not None:
                    send_to_backend(data)

        except (serial.SerialException, OSError) as error:
            logging.error("USB serial disconnected: %s", error)

        finally:
            if connection.is_open:
                connection.close()

        logging.info("Reconnecting in %s seconds...", RECONNECT_DELAY)
        time.sleep(RECONNECT_DELAY)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        logging.info("USB bridge stopped.")
