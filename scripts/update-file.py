"""Writes update.json, which tells phones about a version of the app, next to its APK.
Usage: update-file.py folder versionCode versionName"""

import hashlib
import json
import sys
from pathlib import Path

folder, code, name = sys.argv[1:]
[apk] = Path(folder).glob("*.apk")
data = apk.read_bytes()
Path(folder, "update.json").write_text(json.dumps({
    "versionCode": int(code), "versionName": name, "file": apk.name,
    "size": len(data), "sha256": hashlib.sha256(data).hexdigest(),
}, indent=2) + "\n")
