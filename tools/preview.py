#!/usr/bin/env python3
"""Read-only TV screen preview over the already paired local ADB connection."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import subprocess
import threading
import time
from local_config import load_local_env

ROOT = Path(__file__).resolve().parents[1]
PAGE = """<!doctype html><html lang="ar" dir="rtl"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>شاشة التلفزيون</title>
<style>body{margin:0;height:100dvh;display:flex;flex-direction:column;overflow:hidden;background:#0a121f;color:#f5f8fc;font:18px system-ui}header{flex:0 0 auto;display:flex;align-items:center;justify-content:space-between;padding:14px 24px;gap:20px}h1{font-size:24px;margin:0}p{font-size:14px;color:#afc2d4;margin:6px 0}img{display:block;width:100%;min-height:0;flex:1;object-fit:contain;object-position:top center}button{background:#17283d;color:white;border:1px solid #62738a;border-radius:9px;font:inherit;padding:10px;cursor:pointer}#status{color:#ffdb70}</style>
<header><div><h1>شاشة التلفزيون</h1><p>عرض فقط · تحديث تلقائي كل ثانيتين تقريباً <span id="status"></span></p></div><button onclick="document.querySelector('img').requestFullscreen()">ملء الشاشة</button></header><img alt="الشاشة الحالية للتلفزيون">
<script>const img=document.querySelector('img'),status=document.querySelector('#status');function refresh(){img.src='/screen.png?t='+Date.now()}img.onload=()=>{status.textContent='';setTimeout(refresh,2000)};img.onerror=()=>{status.textContent=' — تعذر تحديث الشاشة. تحقق من الاتصال.';setTimeout(refresh,4000)};refresh();</script></html>"""

class Capture:
    def __init__(self, device):
        adb_path = ROOT / '.tools/platform-tools/adb'
        if not adb_path.exists():
            adb_path = ROOT / '.tools/android-sdk/platform-tools/adb'
        self.adb = [str(adb_path), '-s', device]
        self.env = dict(os.environ, ANDROID_USER_HOME=str(ROOT / '.tools/android-user'))
        self.lock = threading.Lock()
        self.frame = None
        self.timestamp = 0

    def read(self):
        with self.lock:
            if self.frame is not None and time.monotonic() - self.timestamp < 1.5:
                return self.frame
            result = subprocess.run(self.adb + ['exec-out', 'screencap', '-p'], env=self.env,
                                    capture_output=True, timeout=12, check=True)
            if not result.stdout.startswith(b'\x89PNG\r\n\x1a\n'):
                raise RuntimeError('TV did not return a screenshot')
            self.frame = result.stdout
            self.timestamp = time.monotonic()
            return self.frame


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    try:
        config = load_local_env()
    except ValueError:
        parser.error('Invalid .env settings. See .env.example.')
    parser.add_argument('--device', default=config.get('ADB_DEVICE'),
                        help='Current ADB endpoint; defaults to ADB_DEVICE in .env')
    parser.add_argument('--port', type=int, default=8766)
    parser.add_argument('--snapshot', type=Path, help='Save one PNG and exit')
    args = parser.parse_args()
    if not args.device:
        parser.error('Pass --device TV_IP:DEBUG_PORT or set ADB_DEVICE in .env.')
    capture = Capture(args.device)
    if args.snapshot:
        args.snapshot.parent.mkdir(parents=True, exist_ok=True)
        args.snapshot.write_bytes(capture.read())
        args.snapshot.chmod(0o600)
        print(args.snapshot.resolve())
        return

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def reply(self, code, data, mime):
            self.send_response(code)
            self.send_header('Content-Type', mime)
            self.send_header('Content-Length', str(len(data)))
            self.send_header('Cache-Control', 'no-store')
            self.send_header('X-Frame-Options', 'DENY')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if self.headers.get('Host') not in (f'127.0.0.1:{args.port}', f'localhost:{args.port}'):
                return self.reply(403, b'Local preview only', 'text/plain')
            if self.path == '/':
                return self.reply(200, PAGE.encode(), 'text/html; charset=utf-8')
            if self.path.split('?')[0] == '/screen.png':
                try:
                    return self.reply(200, capture.read(), 'image/png')
                except (subprocess.SubprocessError, OSError, RuntimeError):
                    return self.reply(503, b'TV capture unavailable; check ADB connection.', 'text/plain')
            self.reply(404, b'Not found', 'text/plain')

    print(f'TV preview: http://127.0.0.1:{args.port}/ (Ctrl+C to stop)', flush=True)
    ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()

if __name__ == '__main__':
    main()
