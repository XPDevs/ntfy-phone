# Examples

Every example here sends to the same transport the app polls: an ntfy topic, with a
JSON envelope as the message body. Nothing else is needed — no account, no SDK, no
XPDevs service.

Set two values once:

```bash
export NTFY_TOPIC=12345678901234567890    # the line number shown in the app
export NTFY_SERVER=https://ntfy.sh        # or your own ntfy server
```

| Directory | What it shows |
| --- | --- |
| [`bash/`](bash/) | `curl` from any Linux or macOS shell |
| [`python/`](python/) | Python 3 standard library only |
| [`javascript/`](javascript/) | Node.js 18+ with `fetch` |
| [`c/`](c/) | C with libcurl |
| [`github-actions/`](github-actions/) | A workflow that notifies on failure |
| [`home-assistant/`](home-assistant/) | `rest_command` and an automation |
| [`node-red/`](node-red/) | An importable flow |
| [`n8n/`](n8n/) | An importable workflow |
| [`rest/`](rest/) | Raw HTTP, headers and the acknowledgement poll |
| [`ai-agents/`](ai-agents/) | Rules for coding agents using the phone |

The full field reference is in [../README.md](../README.md#the-universal-notification-api).
The complete sender with encryption, avatar checks and acknowledgement waiting is
[`../python/ntfy-phone.py`](../python/ntfy-phone.py).
