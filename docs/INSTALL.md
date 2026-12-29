# Installation

The app requires Android 14/API 34 or newer. Use a built APK, or build it following [Development](DEVELOPMENT.md).

## Connect ADB

1. Put the TV device and computer on the same reachable LAN.
2. Enable Developer options on the TV by selecting its Android TV OS build entry repeatedly, then enable debugging. Menu names vary by device.
3. For Wireless debugging with pairing codes, open **Pair device with pairing code** and run:

   ```bash
   adb pair TV_IP:PAIRING_PORT
   ```

   Enter the code when prompted. Then use the separate connection endpoint from the main Wireless debugging page:

   ```bash
   adb connect TV_IP:DEBUG_PORT
   adb devices -l
   ```

If your device exposes a direct network ADB service instead, connect to its advertised endpoint and accept the TV authorization prompt. Pairing ports and connection ports differ; both can change. Discover advertised endpoints with `adb mdns services`, or read the current address on the TV. Confirm the intended device is listed with status `device` before installing.

The prepared project includes an ADB wrapper using local keys: replace `adb` above with `bash tools/adb.sh`. On another computer, install Google's [SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools).

## Install and open

```bash
adb -s TV_IP:DEBUG_PORT install -r /path/to/app-debug.apk
adb -s TV_IP:DEBUG_PORT shell am start -n home.tv.cameras/.MainActivity
```

Alternatively, from a built project checkout on the verified Google TV Streamer:

```bash
python3 tools/provision.py --device TV_IP:DEBUG_PORT
```

This helper checks the Streamer's device type. For other compatible Android TV devices, use direct ADB installation and verify compatibility separately.

Open **الكاميرات** from the TV Apps list. Enter the recorder's IPv4 address and local username/password, then select **تسجيل الدخول**. The account needs live-view and recording-playback permissions. Credentials are encrypted on the TV; no desktop login form or cloud account is required.

## Updates and recovery

An `install -r` update preserves settings when the application ID and signing key match. Keep the signing key private. A freshly generated key cannot update an installation signed with a different key; `INSTALL_FAILED_UPDATE_INCOMPATIBLE` indicates this mismatch.

Uninstalling the app or factory-resetting the TV removes the saved login. Reauthorize ADB if necessary, reinstall and enter the NVR login on the TV. A network outage does not erase credentials. Use **الاتصال** to change the saved login.

If video does not connect, check LAN reachability and the NVR's local HTTP/RTSP services. If authentication is rejected, check the recorder account rather than assuming the Hik-Connect cloud password is the same. If ADB fails, recheck the current endpoint and TV authorization.
