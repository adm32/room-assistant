"""Writes update.json, which tells phones about a version of the app, next to its APK. The app's profile (.dm), which
lets Android translate the app when it is installed, is described there too.
Usage: update-file.py folder versionCode versionName"""

import hashlib
import json
import sys
from pathlib import Path

folder, code, name = sys.argv[1:]


def describe(file: Path) -> dict:
    data = file.read_bytes()
    return {"file": file.name, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}


[apk] = Path(folder).glob("*.apk")
[profile] = Path(folder).glob("*.dm")
Path(folder, "update.json").write_text(json.dumps({
    "versionCode": int(code), "versionName": name, **describe(apk), "profile": describe(profile),
}, indent=2) + "\n")
