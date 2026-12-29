"""Read optional development settings without executing shell code."""
import os
from pathlib import Path
import shlex

ROOT = Path(__file__).resolve().parents[1]
KEYS = frozenset({'ADB_DEVICE', 'EXPECTED_DEVICE_SERIAL', 'CAMERA_ORDER'})

def load_local_env(path=None, environ=None):
    path = Path(path) if path is not None else ROOT / '.env'
    environ = os.environ if environ is None else environ
    result = {}
    if path.exists():
        for number, line in enumerate(path.read_text().splitlines(), 1):
            line = line.strip()
            if not line or line.startswith('#'):
                continue
            key, separator, value = line.partition('=')
            if not separator or key.strip() not in KEYS:
                raise ValueError(f'Unsupported local setting on line {number}.')
            parts = shlex.split(value, comments=True, posix=True)
            if len(parts) > 1:
                raise ValueError(f'Quote the local setting on line {number}.')
            result[key.strip()] = parts[0] if parts else ''
    result.update({key: environ[key] for key in KEYS if key in environ})
    return result
