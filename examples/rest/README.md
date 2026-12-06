# Raw REST

Ntfy Phone does not expose a public HTTP endpoint of its own. **It listens to an ntfy
topic**, so "calling the API" means publishing to that topic. This keeps the app
lightweight, works behind NAT and needs no XPDevs server.

Two equivalent ways to publish:

## 1. Post the envelope as the body (simplest)

```bash
curl -X POST "https://ntfy.sh/$NTFY_TOPIC" \
  -H "Content-Type: application/json" \
  --data-binary '{
    "v": 2,
    "type": "alert",
    "title": "Deploy finished",
    "message": "Version 42 is live.",
    "source": "deploy-script",
    "priority": 3,
    "tags": ["deploy"],
    "id": "deploy-42"
  }'
```

## 2. Use ntfy's JSON publish endpoint

The envelope becomes a string inside ntfy's own message field. Use a JSON library
rather than hand-escaping:

```bash
python3 - <<'PY'
import json, os, urllib.request
topic = os.environ["NTFY_TOPIC"]
envelope = {"v": 2, "type": "urgent", "title": "Disk full", "message": "sda1 is at 96%."}
body = json.dumps({"topic": topic, "message": json.dumps(envelope)}).encode()
req = urllib.request.Request("https://ntfy.sh/", data=body,
                             headers={"Content-Type": "application/json"})
print(urllib.request.urlopen(req, timeout=20).status)
PY
```

## Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `type` | string | `call`, `alert`, `urgent`, `silent` (also `speak`, `hangup`, `voicemail` for a live call) |
| `title` | string | Title shown in the notification. For a call, the caller name if `name` is absent. |
| `message` | string | The body, spoken for a call, shown otherwise. `text` is the original alias. |
| `priority` | 1–5 or name | `min`, `low`, `default`, `high`, `urgent`; filters against the app's "Ring for" setting |
| `source` | string | Application or service sending it, shown as "via …" |
| `voice` | string | `neural` (bundled voice) or `system` (Android TTS); unknown values use the saved setting |
| `tags` | string[] | Up to 8 short labels |
| `timestamp` | number or ISO-8601 | Event time; seconds or milliseconds |
| `id` | string | Caller event id, echoed in the acknowledgement |
| `session` | string | Call session, used by `speak` and `hangup` |
| `name`, `about`, `avatar` | string | Original call fields: caller name, one-line reason, https photo URL |
| `enc`, `kdf`, `iter`, `salt`, `iv`, `data` | — | Optional sealed envelope; see the README |

The server enforces its own message size limit (4 KB on ntfy.sh by default); the app
additionally refuses bodies over 64 KB and caps every field it stores.

## Acknowledgement

If the app acknowledges the notification, it publishes this on the same topic:

```json
{"v":2,"type":"ack","id":"deploy-42","session":"deploy-42",
 "timestamp":1765000000000,"text":"acknowledged"}
```

Poll for it with `GET /<topic>/json?poll=1&since=<message id>`:

```bash
curl -s "https://ntfy.sh/$NTFY_TOPIC/json?poll=1&since=10m" |
  grep '"type":"ack"'
```

The answer uses the transport that carried the question, so there is no callback
URL, no listening socket and no credential to expose. With a call key set, the
acknowledgement is sealed exactly like other messages.

## Plain text still works

A body that is not JSON is treated as an incoming call and spoken verbatim. That is
the original behaviour and it is kept for old senders:

```bash
curl -d "Build finished. Two tests failing." "https://ntfy.sh/$NTFY_TOPIC"
```
