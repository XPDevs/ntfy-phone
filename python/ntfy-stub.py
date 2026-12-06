#!/usr/bin/env python3
"""Tiny ntfy-compatible stub for local testing: poll endpoint + publish.

Only what the Ntfy Phone client uses:
  GET  /<topic>/json?poll=1&since=<id>   -> NDJSON of messages after <id>
  POST /                                 -> {"topic":...,"message":...,"title":...,"tags":[...]}
"""
import json
import secrets
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

MESSAGES = {}  # topic -> list of dicts, oldest first


def message_id():
    return secrets.token_urlsafe(9).replace("-", "a").replace("_", "b")[:12]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.address_string(), fmt % args))

    def _json(self, code, payload):
        body = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path in ("/v1/health", "/health"):
            return self._json(200, {"healthy": True})
        parts = [p for p in parsed.path.split("/") if p]
        if parts and parts[-1] == "json":
            topic = parts[0]
            since = parse_qs(parsed.query).get("since", [""])[0]
            stored = MESSAGES.get(topic, [])
            start = 0
            if since:
                for i, m in enumerate(stored):
                    if m["id"] == since:
                        start = i + 1
                        break
            lines = []
            for m in stored[start:]:
                lines.append(json.dumps({
                    "id": m["id"],
                    "event": "message",
                    "topic": topic,
                    "time": m.get("time", 0),
                    "title": m.get("title", ""),
                    "message": m.get("message", ""),
                    "tags": m.get("tags", []),
                    "priority": m.get("priority", 3),
                }))
            body = ("\n".join(lines) + ("\n" if lines else "")).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/x-ndjson")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self._json(404, {"error": "not found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length)
        text = raw.decode("utf-8", "replace")
        try:
            payload = json.loads(text or "{}")
        except Exception:
            payload = {}
        if not isinstance(payload, dict):
            payload = {}
        # Like ntfy: POST / publishes {topic, message}; POST /<topic> takes the raw
        # body as the message. The app and the examples use both.
        parts = [p for p in urlparse(self.path).path.split("/") if p]
        topic = payload.get("topic") or (parts[0] if parts else "")
        if not topic:
            return self._json(400, {"error": "missing topic"})
        if payload.get("message") and payload.get("tags") == ["fcm"]:
            return self._json(200, {})
        # Test shortcut: a topic ending in "reset" clears it.
        if topic.endswith("reset"):
            MESSAGES.pop(topic, None)
        message = payload.get("message")
        if message is None:
            message = text
        msg = {
            "id": message_id(),
            "message": message,
            "title": payload.get("title", ""),
            "tags": payload.get("tags", []),
            "priority": payload.get("priority", 3),
            "time": 0,
        }
        MESSAGES.setdefault(topic, []).append(msg)
        self._json(200, {"id": msg["id"]})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8099
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
