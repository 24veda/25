
@echo off
title GRAMSURAKSHA - Arduino USB Bridge

cd /d "%~dp0"

echo ========================================
echo       GRAMSURAKSHA USB BRIDGE
echo ========================================

if "%GS_API_URL%"=="" set /p GS_API_URL=Backend URL [https://two2-2wlm.onrender.com]:

if "%GS_API_URL%"=="" set GS_API_URL=https://two2-2wlm.onrender.com

if "%GS_DEVICE_ID%"=="" set /p GS_DEVICE_ID=Device ID [GS-UNO-001]:

if "%GS_DEVICE_ID%"=="" set GS_DEVICE_ID=GS-UNO-001

if "%GS_DEVICE_TOKEN%"=="" set /p GS_DEVICE_TOKEN=Registered device token:

if "%GS_COM_PORT%"=="" set /p GS_COM_PORT=Arduino COM port [COM5]:

if "%GS_COM_PORT%"=="" set GS_COM_PORT=COM5

set GS_BAUD_RATE=9600

python -m pip install pyserial requests

python gs_usb_bridge.py --port "%GS_COM_PORT%" --baud 9600 --device "%GS_DEVICE_ID%" --token "%GS_DEVICE_TOKEN%" --api "%GS_API_URL%"

pause
