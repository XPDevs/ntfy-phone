#!/usr/bin/env python3
"""Send a notification from Python with no third-party packages.

    NTFY_TOPIC=12345678901234567890 python3 send.py

For calls, encryption, avatar checks and acknowledgement waiting, use the full
sender: python3 ../../python/ntfy-phone.py
"""

import json
import os
import time
import urllib.request

TOPIC = os.environ["NTFY_TOPIC"]  # the line number shown in the app
SERVER = os.environ.get("NTFY_SERVER", "https://ntfy.sh").rstrip("/")

envelope = {
    "v": 2,
    "type": "alert",                 # call, alert, urgent or silent
    "title": "Deploy finished",
    "message": "Version 42 is live on production.",
    "source": "deploy-script",       # shown in the app and the notification
    "priority": 3,                   # 1 min .. 5 urgent
    "tags": ["deploy", "production"],
    "timestamp": int(time.time() * 1000),
    "id": "deploy-42",               # echoed back by the acknowledgement
}

request = urllib.request.Request(
    f"{SERVER}/{TOPIC}",
    data=json.dumps(envelope).encode("utf-8"),
    method="POST",
    headers={"Content-Type": "application/json; charset=utf-8"},
)
with urllib.request.urlopen(request, timeout=20) as response:
    print("sent", response.status)
