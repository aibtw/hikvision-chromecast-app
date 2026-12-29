#!/usr/bin/env python3
"""Install/update the TV app and retain its encrypted on-TV login."""
import argparse
import os
from pathlib import Path
import re
import subprocess
from local_config import load_local_env

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'home.tv.cameras'

def layout_bytes(raw):
    if not raw.strip():
        return None
    ids = [item.strip() for item in raw.split(',')]
    if (any(not re.fullmatch(r'[1-9][0-9]{0,9}', item) or int(item) > 2147483647
            for item in ids) or len(set(ids)) != len(ids)):
        raise ValueError('CAMERA_ORDER must contain unique positive channel numbers separated by commas.')
    data = ','.join(ids).encode('ascii')
    if len(data) > 4096:
        raise ValueError('CAMERA_ORDER exceeds 4096 bytes.')
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    try:
        config = load_local_env()
    except ValueError:
        parser.error('Invalid .env settings. See .env.example.')
    parser.add_argument('--device', default=config.get('ADB_DEVICE'),
                        help='Current ADB connection endpoint; defaults to ADB_DEVICE in .env')
    parser.add_argument('--layout-only', action='store_true',
                        help='Apply the layout and reopen the app without installing an APK')
    parser.add_argument('--reset-layout', action='store_true',
                        help='Restore numerical order on this TV, ignoring CAMERA_ORDER for this run')
    args = parser.parse_args()
    try:
        layout = b'' if args.reset_layout else layout_bytes(config.get('CAMERA_ORDER', ''))
    except ValueError as error:
        parser.error(str(error))
    if args.layout_only and layout is None:
        parser.error('Set CAMERA_ORDER or use --reset-layout to restore numerical order.')
    if not args.device:
        parser.error('Pass --device TV_IP:DEBUG_PORT or set ADB_DEVICE in .env.')
    env = dict(os.environ, ANDROID_USER_HOME=str(ROOT / '.tools/android-user'))
    adb_path = ROOT / '.tools/platform-tools/adb'
    if not adb_path.exists():
        adb_path = ROOT / '.tools/android-sdk/platform-tools/adb'
    adb = [str(adb_path), '-s', args.device]
    def run(cmd, **kw):
        return subprocess.run(adb + cmd, env=env, check=True, **kw)
    model = run(['shell', 'getprop', 'ro.product.device'], capture_output=True, text=True).stdout.strip()
    if model != 'kirkwood':
        raise SystemExit('Selected device is not a Google TV Streamer. Use direct ADB for other compatible devices.')
    expected = config.get('EXPECTED_DEVICE_SERIAL')
    if expected:
        actual = run(['shell', 'getprop', 'ro.serialno'], capture_output=True, text=True).stdout.strip()
        if actual != expected:
            raise SystemExit('Device identity does not match local configuration. Installation stopped.')
    if not args.layout_only:
        run(['install', '-r', str(ROOT / 'app/build/outputs/apk/debug/app-debug.apk')])
    if layout is not None:
        # Keep preferences independent of recorder credentials and replace only after a full write.
        script = ('umask 077 && mkdir -p files && cat > files/camera-order.tmp && '
                  'mv files/camera-order.tmp files/camera-order.csv')
        run(['shell', '-T', f"run-as {PACKAGE} sh -c '{script}'"], input=layout)
        print('TV layout updated.' if layout else 'TV layout reset.')
    run(['shell', 'am', 'force-stop', PACKAGE])
    run(['shell', 'am', 'start', '-n', PACKAGE + '/.MainActivity'])
    print('App opened. Existing login retained. New installations show the TV login screen.')


if __name__ == '__main__':
    main()
