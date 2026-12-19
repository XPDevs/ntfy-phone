# Ntfy Phone

An Android app that turns a private [ntfy](https://ntfy.sh) topic into calls, spoken
messages and notifications. **Anything that can send an HTTP request can notify the
phone**: an AI coding agent, a shell script, a home server, a website, a CI pipeline,
Home Assistant, Node-RED, n8n or a monitoring system.

The phone is the receiver. There is no account, no subscription, no advert, no
analytics and no XPDevs server. Messages travel over [ntfy](https://ntfy.sh), a small
open-source publish/subscribe relay you can use publicly or host yourself.

Built by [XPDevs](https://github.com/XPDevs). Package `dev.ntfyphone`.
**Status: 2.5.0** — builds, unit tests and emulator call tests pass; not published on
any store yet.
Android 8.0+ (API 26), target API 36.

![The main screen](screenshots/shot-home.png)

## What it does

- **Real incoming calls.** A self-managed Telecom connection, a full-screen call
  screen, ringing and vibration, the system call UI and an ongoing call card — not
  just a notification.
- **Two-way AI calls, both ways.** Answer an incoming call, or tap **Call my AI** on
  the home screen to ring your agent with a ringback tone. Once answered, speak:
  when you stop, the phone sends your words to the agent as a `talk` message, closes
  the microphone while the reply is read out, then listens again. Mute closes the
  microphone; Speaker chooses phone, loudspeaker or Bluetooth. A call nobody answers,
  on either side, is published as `missed`.
- **A universal notification API.** One JSON envelope with `title`, `message`,
  `priority`, `type`, `voice`, `source`, `tags`, `timestamp` and `id`, plus
  acknowledgement. Four types: `call`, `alert`, `urgent` and `silent`.
- **On-device speech.** A Piper `en_US-kristin` VITS voice runs through sherpa-onnx
  inside the app, with Android's own TTS as the fallback. No cloud text-to-speech and
  no audio upload. For two-way calls, Android's speech recogniser turns your speech
  into text: the on-device recogniser is preferred where available, with the phone's
  default speech service as fallback. The app records no audio.
- **Acknowledgement and bounded repeats.** The phone can report that a notification
  was seen, and can ring again a limited number of times (0–3) if it was not.
- **Recognisable senders.** A caller or notification shows the source, the title,
  the message, tags and an optional photo.
- **Voicemail, history and a notification inbox.** A call that is declined or rings
  out becomes voicemail. Alerts, urgent messages and silent notes are kept in the
  notification list even when they never ring.
- **Ring control.** Per-type ring switches, a minimum priority, quiet hours, snooze
  and call waiting. Settings are stored in `SharedPreferences`, so they survive
  updates, reboots and restarts.
- **Optional end-to-end encryption.** With a shared call key, the whole envelope is
  sealed with AES-256-GCM and a fresh random salt per message before it reaches the
  relay. The phone seals its acknowledgements too.
- Smaller things kept from earlier versions: a home-screen line widget, a
  quick-settings mute tile, an app lock, and a licences screen for the bundled
  open-source parts.

<table>
<tr>
<td><img src="screenshots/shot-call.png" width="200" alt="Incoming call"></td>
<td><img src="screenshots/shot-speaking.png" width="200" alt="Call in progress"></td>
<td><img src="screenshots/shot-history.png" width="200" alt="Call history"></td>
<td><img src="screenshots/shot-voicemail.png" width="200" alt="Voicemail"></td>
</tr>
<tr>
<td align="center">Incoming call</td>
<td align="center">Speaking</td>
<td align="center">Call history</td>
<td align="center">Voicemail</td>
</tr>
<tr>
<td><img src="screenshots/shot-settings-line.png" width="200" alt="Settings, Line tab"></td>
<td><img src="screenshots/shot-settings-calls.png" width="200" alt="Settings, Calls tab"></td>
<td><img src="screenshots/shot-settings-voice.png" width="200" alt="Settings, Voice tab"></td>
<td><img src="screenshots/shot-settings-privacy.png" width="200" alt="Settings, Privacy tab with the call encryption key"></td>
</tr>
<tr>
<td align="center">Settings: Line</td>
<td align="center">Settings: Calls</td>
<td align="center">Settings: Voice</td>
<td align="center">Settings: Privacy</td>
</tr>
</table>

<sub>From the 2.3.2 build on Android 16 (API 36). The line number and key in these
screenshots belong to a throwaway emulator, not a real phone. The 2.4.0 layout keeps
the same design and adds Notifications, ring switches and repeat controls.</sub>

## Who it is for

- Developers who want their **AI agent** to ring them when a long task finishes, needs
  a decision, or fails.
- **Homelab and server** owners who want a real ring for a disk, backup or uptime
  event instead of another badge.
- **CI/CD** authors who want a failing pipeline to reach a person, not a channel.
- **Home Assistant, Node-RED and n8n** users who already have an HTTP action.
- **Websites and apps** that need a one-line "tell my phone" side channel.
- Anyone who wants a notification receiver that is **small, local-first and free of
  accounts**.

It is not a team pager, a group chat or a replacement for emergency services. One
topic normally belongs to one phone.

## How it works

```
 sender ──HTTP POST──▶ ntfy topic ◀──poll every 1.5 s── Ntfy Phone ──▶ Telecom / notification / on-device TTS
 (script, agent,          (public relay
  server, website)        or your own)
        ▲                                                        │
        └──────────────── ack envelope on the same topic ◀───────┘
```

1. The app polls `https://ntfy.sh/<topic>/json?poll=1&since=<last id>`. The cursor is
   persisted, so a reconnect resumes from the last seen id. A process death between
   storing the cursor and handling a message can drop that one message.
2. A message body that is JSON with a `type` is an envelope. Anything else is plain
   text and still rings, so senders written for older versions keep working.
3. `call` starts a self-managed Telecom call. `alert`, `urgent` and `silent` are
   stored in the notification list; whether they ring depends on the per-type switch,
   the minimum priority and quiet hours.
4. Once a call is answered, the message is cleaned for speech (links, markup and emoji
   removed) and spoken by the bundled voice. `speak` messages add lines to the same
   call; `hangup` ends it.
5. When the call ends — by the sender, by the user, or by a ring-out — the app writes
   history, saves voicemail if needed, releases audio and closes the Telecom
   connection.
6. If the user answers or taps **Acknowledge**, the app publishes a small `ack`
   envelope on the same topic. Because the answer travels on the transport that
   carried the question, no callback URL, open port or callback credential is needed.

The topic name *is* the secret. Anyone who knows it can publish to it, and on the
public ntfy.sh anyone who knows it can also read what is published there. Treat it
like a bearer token, or turn on encryption.

## Install

There is no store listing yet, so install from source. You need JDK 17 and an Android
SDK with **platform 36** and **build-tools 35**, plus `curl`, `unzip` and `tar` with
bzip2 support.

```bash
git clone https://github.com/XPDevs/ntfy-phone.git
cd ntfy-phone
export ANDROID_HOME=/path/to/android-sdk     # or write android/local.properties
./scripts/fetch-assets.sh                    # ~85 MB, pinned by SHA-256
./scripts/build-apk.sh debug
adb install -r dist/app-arm64-v8a-debug.apk  # x86_64 slice for an emulator
```

Open the app, finish the two-step setup, and allow notifications (and, on Android 14+,
full-screen intents if you want the call screen over the lock screen). The main screen
shows a 20-digit **line number**. That number is the ntfy topic; keep it private.

`fetch-assets.sh` downloads the sherpa-onnx AAR and the Piper voice, the only two large
build inputs. They are gitignored so a clone stays small; both are pinned by SHA-256.

## Configure ntfy

The app works with the public server or your own:

| Setting | Value |
| --- | --- |
| Server | `https://ntfy.sh` (default) or `https://ntfy.example.com` |
| Topic | the 20-digit line number, or any topic name on your server |

Change the server in **Settings → Line → Server**. The app polls
`<server>/<topic>/json`, so it works with any ntfy-compatible server, including the
bundled `python/ntfy-stub.py` for local testing. The app does not use ntfy
subscriptions, accounts or access tokens; put private servers behind HTTPS and, if
needed, an unguessable topic.

**Prefer HTTPS.** Android's network policy allows cleartext only for `localhost`,
`127.0.0.1` and the emulator host `10.0.2.2`, so a `http://` address on a LAN or the
internet is blocked even though Settings accepts the text. Use HTTPS for every remote
or LAN server. The app warns on the main screen and in Settings whenever the configured
URL starts with `http://`, because even a permitted local HTTP connection is readable
on the network.

**The topic is a password.** The app generates it with `SecureRandom` (20 decimal
digits, about 66 bits), shows it once you are set up, and never writes it to logcat.
On public ntfy.sh, anyone with the topic can read unencrypted messages and publish to
your phone. Use encryption for anything private, and rotate the line (Settings →
Privacy → Reset everything) if the number leaks.

## Send notifications

The sender script needs Python 3 and nothing else, unless you use encryption.

```bash
python3 python/ntfy-phone.py call --topic 12345678901234567890 \
  "Build finished. Two tests are still failing, I'm looking at them now." \
  --name "Buffy" \
  --about "Build finished, two tests failing" \
  --avatar https://example.com/buffy.png \
  --priority high
```

```
CALL_SENT id=AbC123 session=6f1c... name=Buffy priority=4 chars=64
```

| Command | What it does |
| --- | --- |
| `call` | Rings the phone and speaks the text once answered |
| `notify --type alert` | Standard notification, kept in the notification list |
| `notify --type urgent` | High-priority notification, rings with an urgent channel |
| `notify --type silent` | Stored without ringing |
| `say --session ID` | Speaks another line into the call that is already open |
| `end --session ID` | Hangs the call up |
| `voicemail` | Drops a message into the voicemail menu without ringing |
| `serve` | Runs an agent loop: answers `dial`, replies to each `talk` line with `speak` |

An agent that can be called runs the loop with `serve`. It answers `dial` with
`answer` (its text is an optional greeting), and for every `talk` transcript it runs
`--exec` with the text on stdin and the turn in `NTFY_USER_TEXT` / `NTFY_SESSION`, then
sends the command's stdout back as `speak`:

```bash
python3 python/ntfy-phone.py serve --topic "$NTFY_TOPIC" --name "Buffy" \
  --about "Your AI is on the line" --greeting "Hello, how can I help?" \
  --exec "python3 my_agent.py"
```

`--once` exits after the first answered call ends; `--timeout SECONDS` stops the loop.
Without `--exec`, `serve` only prints `HEARD` lines.

Options: `--topic` (or `NTFY_TOPIC`), `--key` (or `NTFY_KEY`), `--server` (default
`https://ntfy.sh`), `--name`, `--title`, `--about`/`--summary` (90 characters),
`--avatar`/`--image` (public https PNG, 3 MB cap), `--priority` (`min`…`urgent` or
1–5), `--source`, `--tag` (repeatable), `--id`, `--timestamp`, `--voice`
(`neural`/`system`), `--session`, `--wait-ack [SECONDS]`, `--plain`, `--dry-run`,
`--decrypt`.

Exit codes: `0` sent (and acknowledged when `--wait-ack` was used), `3` a required call
detail is missing or the avatar is unusable, `4` no topic / no text / bad value /
missing crypto library, `5` network failure, `6` no acknowledgement within the timeout.

With `--wait-ack`, the script polls the topic after publishing and prints `ACKED …`
when the user answers or acknowledges, `DECLINED` or `HUNG_UP` when the call is ended,
or exits 6 when none arrives:

```bash
python3 python/ntfy-phone.py call --topic "$NTFY_TOPIC" --wait-ack 120 \
  --name "Coding agent" --about "Awaiting your decision" \
  "The migration is ready. Should I apply it to production?"
```

The same thing with plain `curl` — the envelope body is the whole message:

```bash
curl -X POST "https://ntfy.sh/$NTFY_TOPIC" \
  -H 'Content-Type: application/json' \
  --data-binary '{"v":2,"type":"alert","title":"Deploy finished",
  "message":"Version 42 is live.","source":"ci","priority":3,"id":"deploy-42"}'
```

More ready-to-adapt senders are in [`examples/`](examples/): Bash, Python,
JavaScript/Node, C/libcurl, GitHub Actions, Home Assistant, Node-RED, n8n, raw REST
and rules for AI coding agents.

## The universal notification API

The API is the ntfy HTTP API: publish to a topic. The message body is a JSON envelope.
There is no custom header JSON; ntfy does not support arbitrary JSON headers, so the
envelope travels as the message itself (or as the `message` string in ntfy's own JSON
publish body — see [`examples/rest`](examples/rest/)).

### Envelope

```json
{
  "v": 2,
  "type": "alert",
  "title": "Deploy finished",
  "message": "Version 42 is live.",
  "priority": 3,
  "source": "ci",
  "tags": ["deploy", "production"],
  "timestamp": 1765000000000,
  "id": "deploy-42",
  "voice": "neural"
}
```

| Field | Required | Meaning | Default |
| --- | --- | --- | --- |
| `type` | no | `call`, `alert`, `urgent`, `silent`, or the live-call controls `speak`, `hangup`, `voicemail` | `call` for a bare text or JSON body; `alert` for `notify` |
| `title` | no | Title shown in the notification. For a call, the caller name if `name` is absent | sender name, then the ntfy title, then "Notification" |
| `message` | yes for a notification | Spoken for a call, shown otherwise. Alias: `text` | — |
| `priority` | no | 1 (min) to 5 (urgent), or `min`, `low`, `default`, `high`, `urgent` | the ntfy message priority, else 3 |
| `source` | no | Application or service sending it, displayed as "via …" | — |
| `voice` | no | `neural` (bundled) or `system` (Android TTS) | the saved setting |
| `tags` | no | Up to 8 short labels; a leading `#` is stripped | none |
| `timestamp` | no | Event time: epoch seconds, epoch milliseconds or an ISO-8601 string. Used for notification times; call history records the receive time | the ntfy message time, else receive time |
| `id` | no | Caller event id, echoed in the acknowledgement and used to de-duplicate | the ntfy message id |

Call fields from the original protocol are still supported: `session` (call session),
`name` (caller name), `about`/`summary` (one-line reason) and `avatar`/`image` (public
https photo). An over-long field is truncated; a body over 64 KB, a message over 8 000
characters, an unknown type or unparseable JSON is ignored safely (logged at info
level, never shown as garbage). A JSON body with no `type` is treated as plain text.

### Types

| Type | Presentation | Rings? |
| --- | --- | --- |
| `call` | Incoming-call UI, then speaks the message | Yes, if Calls are enabled and priority passes |
| `alert` | Standard Android notification, stored in Notifications | Depends on the Alerts switch, priority and quiet hours |
| `urgent` | High-priority notification channel | Depends on the Urgent switch, priority and quiet hours |
| `silent` | Stored only | Never |
| `voicemail` | Stored in the voicemail inbox | Never |
| `speak` / `hangup` | Act on an open call with the same `session` | — |
| `ack` | A phone's acknowledgement; ignored as an incoming event | — |

Plain text without JSON still rings and is spoken verbatim. New senders should send
both `message` and `text` (the Python script does), so an older app still speaks the
content.

### Acknowledgement

When the user answers a call or taps **Acknowledge**, the phone publishes:

```json
{"v":2,"type":"ack","id":"deploy-42",
 "timestamp":1765000000000,"text":"acknowledged"}
```

The `id` matches what the sender supplied; a call acknowledgement also carries its
`session`. Poll the topic for it with
`GET /<topic>/json?poll=1&since=<message id>` (the Python `--wait-ack` does this for
you), or subscribe normally. If a call key is set, the acknowledgement is sealed with
the same key. There is no database and no cloud state: the ack is just another message
on the same topic.

Repeats are local to the phone. The user chooses 0–3 repeats and a wait (30 seconds,
1, 2 or 5 minutes). A repeat is cancelled when the notification is acknowledged,
answered, declined or dismissed, and everything is cleared when the line stops.
Senders cannot force an unlimited ring.

### Errors and limits

- Invalid or oversized payloads are ignored without a crash; the poll loop continues.
- `timestamp` values before 2000 or far in the future fall back to the receive time.
- An avatar URL must be `https`, resolve to a public address, return an image and be
  at most 3 MB. Redirects are revalidated at every hop (at most 3).
- A sealed message that this phone cannot open appears once as "Encrypted call" and
  says the key is missing; it never rings with garbage.
- The app keeps up to 200 alerts/urgent/silent notifications and trims history and
  image caches as before.

## AI agents

AI agents are a first-class integration, not the only one. A coding agent should send
a short summary, one event at a time, and wait for an acknowledgement only when the
next step depends on the user.

```bash
python3 python/ntfy-phone.py call --topic "$NTFY_TOPIC" \
  --name "Coding agent" --about "Build finished" --source coding-agent \
  --priority high --wait-ack 120 \
  "The build finished. Two tests still fail; I am fixing them now."
```

Recommendations for agent rules files:

- Say who you are with `--name` and `--source`.
- Send a summary a person can understand out loud, not a log.
- Use `--wait-ack` once and stop if no answer arrives; do not loop.
- Never put credentials, tokens or customer data in a message.
- `call` for "a human is needed", `alert` for status, `silent` for records.

[`examples/ai-agents/AGENTS.md`](examples/ai-agents/AGENTS.md) is a ready-to-copy rules
snippet for Claude Code, Codex, Cursor and similar tools.

## Scripts and servers

Every example posts the same envelope to `https://<server>/<topic>`:

| Environment | Example |
| --- | --- |
| Linux/macOS shell | [`examples/bash/notify.sh`](examples/bash/notify.sh) |
| Python 3, no packages | [`examples/python/send.py`](examples/python/send.py) |
| Node.js 18+ | [`examples/javascript/send.mjs`](examples/javascript/send.mjs) |
| C with libcurl | [`examples/c/send.c`](examples/c/send.c) |
| GitHub Actions | [`examples/github-actions/notify.yml`](examples/github-actions/notify.yml) |
| Home Assistant | [`examples/home-assistant/configuration.yaml`](examples/home-assistant/configuration.yaml) |
| Node-RED | [`examples/node-red/flow.json`](examples/node-red/flow.json) |
| n8n | [`examples/n8n/workflow.json`](examples/n8n/workflow.json) |
| Raw HTTP | [`examples/rest/`](examples/rest/) |

For a cron job or systemd timer, the shell example is the whole integration. For a
server, publish from the same process that handles the event; there is no SDK to
install.

## Encryption

Encryption is optional and off until a key is set. It is end-to-end between the sender
and the phone: the relay stores and serves ciphertext only.

**On the phone:** Settings → Privacy → Call encryption → *New key*, then *Save and
copy key*. The key goes to the clipboard.

**In the sender:** pass the same key.

```bash
python3 python/ntfy-phone.py call --topic "$NTFY_TOPIC" --key "$NTFY_KEY" \
  "Encrypted hello" --name "Buffy" --about "Testing encryption"
```

```
CALL_SENT id=AbC123 session=6f1c... name=Buffy priority=default chars=15 sealed=aes-256-gcm
```

- Cipher: **AES-256-GCM**, 12-byte random IV per message, 128-bit tag. The plaintext is
  the whole envelope, so caller name, reason, photo URL, spoken text and session id are
  all inside the seal.
- Key derivation: **PBKDF2-HMAC-SHA256**, 120 000 iterations, 32-byte key, and a
  **fresh 16-byte random salt per message**. The salt travels in the wrapper, so
  identical messages never produce identical ciphertext. Messages sealed by older
  versions with the fixed `ntfy-phone-v1` salt are still accepted.
- When a key is set, the phone seals the notes and acknowledgements it publishes, and
  uses a neutral notification title so the caller name does not leak.
- A wrong key fails the GCM tag check; the message is rejected rather than displayed.
- The Python side needs the `cryptography` package: `pip install cryptography`.

Wrapper format (the whole message body):

```json
{"v":1,"enc":"aes-256-gcm","kdf":"pbkdf2-sha256","iter":120000,
 "salt":"<base64>","iv":"<base64>","data":"<base64 ciphertext+tag>"}
```

What encryption does **not** hide: the topic, the fact that a message was sent, its
approximate size and timing, or the download of an avatar from its host. Use a
self-hosted ntfy server over HTTPS if that metadata matters.

## Self-host ntfy

The app only needs a server that implements ntfy's poll and publish endpoints.

```bash
docker run -p 80:80 -v /var/cache/ntfy:/var/cache/ntfy binwiederhier/ntfy serve
```

Put it behind HTTPS (a reverse proxy with a certificate), set the server URL in the app
to `https://ntfy.example.com`, and keep the topic unguessable. A minimal config:

```yaml
# /etc/ntfy/server.yml
base-url: "https://ntfy.example.com"
listen-http: ":2586"
cache-file: "/var/cache/ntfy/cache.db"
cache-duration: "24h"
behind-proxy: true
```

If you enable ntfy authentication, the app has no token field yet, so use a topic that
is unguessable and keep the server on a trusted network or behind a VPN. A local stub
(`python/ntfy-stub.py`) is included for tests and offline demos:

```bash
python3 python/ntfy-stub.py 8099 &
python3 python/ntfy-phone.py call --server http://localhost:8099 \
  --topic 12345678901234567890 --name Test --about "Local test" "Hello from the stub"
```

## Build the Android application

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./scripts/fetch-assets.sh
./scripts/build-apk.sh debug        # debug APKs, one per ABI
./scripts/build-apk.sh release      # signed release APKs, needs credentials
```

`scripts/build-apk.sh` downloads Gradle 8.11.1 into `~/.cache/ntfy-phone` and verifies
it by SHA-256; there is no committed wrapper. Artifacts are copied to `dist/`.

Run the automated tests with:

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./scripts/test.sh       # Kotlin/JVM unit tests + Python sender tests
```

The release build never uses the debug key. Without signing credentials it fails with
an explanation instead of producing an unsigned or debug-signed artifact. Provide
either environment variables:

```bash
export NTFY_PHONE_KEYSTORE=/secure/ntfy-phone.jks
export NTFY_PHONE_KEYSTORE_PASSWORD=...
export NTFY_PHONE_KEY_ALIAS=ntfyphone
export NTFY_PHONE_KEY_PASSWORD=...
```

or a gitignored `android/keystore.properties`:

```properties
storeFile=/secure/ntfy-phone.jks
storePassword=...
keyAlias=ntfyphone
keyPassword=...
```

`storeFile` may be absolute or relative to `android/`. Never commit the keystore,
passwords or `keystore.properties`; `.gitignore` already excludes them.

## Build a release AAB

```bash
./scripts/build-aab.sh
# or: ./scripts/build-apk.sh bundle
python3 scripts/check-16kb.py dist/app-release.aab
```

The reproducible command produces `dist/app-release.aab` with the version in
`android/app/build.gradle.kts` (`versionCode`/`versionName`). Before uploading, the
16 KB checker reads every bundled `.so` and verifies each ELF `PT_LOAD` segment and
APK zip offset is aligned to 16 384 bytes. See [`docs/TESTING.md`](docs/TESTING.md)
for the result on this build.

Google Play still needs a listing, a data safety form, screenshots and a privacy policy
URL. [`PRIVACY.md`](PRIVACY.md) is ready to publish and
[`docs/PLAY_DATA_SAFETY.md`](docs/PLAY_DATA_SAFETY.md) maps the app's behaviour to the
form's questions; neither is a claim that a form has been submitted.

## Security and privacy

- **Topic generation.** `SecureRandom` produces 20 decimal digits (about 66 bits), not
  `kotlin.random.Random`. The topic is never logged.
- **Transport.** HTTPS is the default and is required for any LAN or remote server.
  Android permits cleartext only to `localhost`, `127.0.0.1` and `10.0.2.2`; the app
  warns on the main screen and in Settings whenever the configured URL is `http://`,
  and plain HTTP is only appropriate for local testing.
- **Payload safety.** Bodies are capped at 64 KB, fields are truncated to fixed limits,
  JSON is parsed with `org.json`, and malformed input is ignored rather than crashing
  the listener. Unknown types are dropped.
- **Caller images.** Only `https`; resolved addresses must be public unicast (loopback,
  private, link-local, CGNAT, multicast, documentation, transition ranges such as
  6to4/NAT64/Teredo and reserved ranges are refused); redirects are followed at most
  three times and **revalidated at every hop**; the body is sniffed for a real image
  MIME type and capped at 3 MB; connect and read timeouts apply. The hostname is
  resolved once for validation and again by the platform when connecting; HTTPS
  certificate validation still has to match the requested host, but this is not a
  network sandbox against a malicious DNS server (see `PRIVACY.md`).
- **Encryption.** AES-256-GCM with a random salt and IV per message, unique salts, and
  legacy messages still accepted. Wrong keys fail the authentication check. Keys are
  never logged or put in notifications.
- **Components.** Only the launcher activity, the Telecom connection service (protected
  by `BIND_TELECOM_CONNECTION_SERVICE`), the quick-settings tile (protected by
  `BIND_QUICK_SETTINGS_TILE`) and the widget provider are exported. Settings, history,
  notifications, voicemail and the call screen are not. `SYSTEM_ALERT_WINDOW` and the
  overlay UI were removed; the call screen uses `USE_FULL_SCREEN_INTENT`, which Android
  14+ grants per app, with a one-time prompt.
- **Foreground services.** `remoteMessaging` covers the message stream and `phoneCall`
  covers an answered self-managed call. `dataSync` is gone because the app does not
  sync data.
- **No tracking.** No analytics, crash reporting, advertising identifier or third-party
  SDK beyond AndroidX, Material and the bundled sherpa-onnx runtime.

What the app stores and how to delete it is in [`PRIVACY.md`](PRIVACY.md). In short:
settings, history, voicemail, the notification list, seen ids and an image cache live
in the app's private storage; backup is disabled; Settings → Privacy → Reset everything
deletes them and generates a new line.

## Tests

```bash
# one-time shell setup
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk

./scripts/test.sh
```

- 60 JVM unit tests cover topic generation, notification ID stability/ranges, envelope
  parsing (missing, invalid, legacy and oversized fields, the new call types),
  priorities, encryption round-trips, wrong keys, acknowledgement JSON, repeat limits,
  URL/IP validation, image sniffing and payload limits.
- 29 Python tests cover the sender's envelope, aliases, tag normalisation, priorities,
  timestamps, avatar URL/SSRF rules, the `serve` agent state machine and AES-GCM
  compatibility (the crypto tests need `cryptography`).
- `docs/TESTING.md` lists the emulator checks run for 2.5.0: outgoing and incoming
  calls against a local ntfy stub and the Python agent, decline, ring-out and
  unanswered `missed` messages, speaker routes and mute. Real speech recognition audio
  could not be fed to the emulator, so transcription itself was not heard; see that
  file for the gaps.

## Known limitations and Play blockers

- Not published on Google Play. A listing, screenshots, a hosted privacy policy URL and
  a submitted Data Safety form are still required.
- `USE_FULL_SCREEN_INTENT` is declared for the call screen. Google Play restricts this
  permission to calling and alarm apps; Ntfy Phone is a calling app, but the
  declaration still has to be justified in the Play Console. Calls continue as
  notifications if the permission is refused.
- ntfy authentication is not supported in the app yet; use an unguessable topic or a
  private server behind HTTPS/VPN.
- Acknowledgement is best-effort. It depends on the phone being online long enough to
  publish and on the sender polling the topic; there is no delivery receipt from ntfy.
- Repeats are scheduled with `AlarmManager` and can be delayed by Doze or battery
  restrictions. If Android refuses to start the call service in the background, a due
  repeat is delivered as an urgent notification with Acknowledge and Dismiss instead
  of the call screen.
- One call at a time, with a small call-waiting queue. A call kept alive without its
  screen runs for at most ten minutes, and the microphone is closed while the call
  screen is not open.
- Two-way calls need a speech recognition service on the phone. Where the on-device
  recogniser has no language pack, the app falls back to the phone's default service;
  if recognition keeps failing, the call stays one-way (listen only). What you say is
  sent to the agent as a `talk` message over ntfy, so the same server visibility and
  optional encryption apply to it as to every other message.
- The app polls every 1.5 s while listening; there is no push (FCM) path by design.

## Repository layout

```
README.md                    this file
PRIVACY.md                   the privacy policy, also bundled in the app
THIRD_PARTY_NOTICES.md       licences of bundled components and assets
docs/TESTING.md              commands run and what remains untested
docs/PLAY_DATA_SAFETY.md     behaviour mapped to the Play Data Safety form
android/                     Gradle project (Kotlin + XML layouts)
  app/src/main/java/dev/ntfyphone/
  app/src/main/res/
  app/src/test/java/dev/ntfyphone/
  app/build.gradle.kts
python/ntfy-phone.py         the sender agents and scripts run
python/ntfy-stub.py          tiny ntfy-compatible server for local testing
python/test_ntfy_phone.py    sender tests
examples/                    Bash, Python, JS, C, CI, home automation, REST, agents
scripts/fetch-assets.sh      downloads the two large build inputs (pinned SHA-256)
scripts/build-apk.sh         debug, release and bundle builds with pinned Gradle
scripts/build-aab.sh         the release AAB command
scripts/check-16kb.py        16 KB native-library checker
scripts/test.sh              Kotlin and Python tests
screenshots/                 screenshots of the app
```

The sherpa-onnx Android runtime (48 MB AAR) and the Piper voice (19 MB model plus
dictionaries) are **not** committed. `scripts/fetch-assets.sh` downloads both from
their official `k2-fsa/sherpa-onnx` releases and verifies their SHA-256.

## Licence and credits

Ntfy Phone is free software under the **GNU General Public License, version 3**. The
full text is in [`LICENSE`](LICENSE). Third-party components and their licences are
listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) by k2-fsa for the on-device TTS
  runtime.
- Piper `en_US-kristin-medium` (MIT, rhasspy/piper) for the voice and espeak-ng data.
- [ntfy](https://ntfy.sh) for the relay and its simple HTTP API.
- Material 3 for the design language.
