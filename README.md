# Ntfy Phone

An Android app that turns a private [ntfy](https://ntfy.sh) topic into an incoming phone call.

An AI agent publishes a small JSON message. The phone rings like a real call, shows who is calling and why, and once you answer it reads the message out loud with a voice that runs entirely on the device. Then it hangs up.

It is deliberately one-way. The phone never opens a microphone, never records you, and never sends audio anywhere. Everything the agent has to say is spoken; nothing is expected back.

Built by [XPDevs](https://github.com/XPDevs). Package `dev.ntfyphone`. **Status: proof of concept**, debug-signed, not on any store.

![The main screen](screenshots/shot-home.png)

## What it does

- **Real incoming calls.** A self-managed Telecom connection, a full-screen call screen, ringing and vibration, the system call UI and an ongoing call card — not just a notification.
- **On-device speech.** A Piper `en_US-kristin` VITS voice runs through sherpa-onnx inside the app. No cloud text-to-speech, no audio upload. Android's own TTS engine is the fallback.
- **Caller identity.** The agent picks the caller name, a one-line reason, a photo URL and a priority, so a ring is recognisable instead of mysterious.
- **Voicemail, transcripts and history.** A call that is declined, rings out or arrives in quiet hours is kept, never lost. Messages can be replayed, paused, rewound ten seconds and read aloud again.
- **Ring control.** A priority filter ("Normal and up", "Urgent only", …), quiet hours, snooze, call waiting for a second call, auto-start after boot, optional background listening.
- **Optional end-to-end encryption.** With a shared call key, the whole message is sealed with AES-256-GCM before it reaches the relay, and the phone seals its own replies too.
- Smaller things: a home-screen line widget, a quick-settings mute tile, an app lock, and a licences screen for the bundled open-source parts.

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

<sub>Captured from the 2.3.2 build on Android 16 (API 36). The line number and the key in these screenshots belong to the throwaway emulator, not to a real phone.</sub>

## How it works

```
 agent  ──publish JSON──▶  ntfy topic  ◀──poll every 1.5 s──  Ntfy Phone  ──▶  Telecom call  ──▶  on-device TTS
 (python/ntfy-phone.py)    (public relay)                     (foreground service)
```

1. The app polls `https://ntfy.sh/<topic>/json?poll=1&since=<last id>`. The cursor is persisted, so a reconnect never replays or skips a message.
2. A message body that is JSON with a `type` is an envelope (`call`, `speak`, `hangup`, `voicemail`). Anything else is plain text and still rings, so older senders keep working.
3. A `call` becomes a self-managed Telecom call: the ring screen, the audio route, the call card and the notification all come from Android's call stack.
4. Once answered, the text is cleaned for speech (links, markup and emoji removed) and spoken by the bundled voice. `speak` messages add more lines to the same call.
5. When the call ends — by the agent, by you, or by a ring-out — the app writes history, saves voicemail if needed, releases audio and closes the Telecom connection.

The topic name *is* the secret. Anyone who knows it can publish to it, and on the public ntfy.sh server anyone who knows it can also read what is published. Treat it like a bearer token, or turn on encryption.

## Repository layout

```
README.md                  this file
AGENTS.md                  notes for coding agents working in this repo
android/                   the Android app (Gradle project, Kotlin + XML layouts)
  app/src/main/java/dev/ntfyphone/
  app/src/main/res/
  app/build.gradle.kts
python/ntfy-phone.py       the sender an agent runs
python/ntfy-stub.py        tiny ntfy-compatible server for local testing
scripts/fetch-assets.sh    downloads the two large build inputs (pinned SHA-256)
scripts/build-apk.sh       builds the debug APK with a pinned Gradle
screenshots/               screenshots of the app
```

Two things are deliberately **not** committed: the sherpa-onnx Android runtime (48 MB AAR) and the Piper voice (19 MB model plus 20 MB of dictionaries). `scripts/fetch-assets.sh` downloads both from their official `k2-fsa/sherpa-onnx` release URLs and verifies their SHA-256, so a clone stays small and the build is still reproducible.

## Build

Requirements:

- JDK 17
- Android SDK with **platform 36** and **build-tools 35**
- `curl`, `unzip`, `tar` with bzip2 support

```bash
export ANDROID_HOME=/path/to/android-sdk     # or write android/local.properties
./scripts/fetch-assets.sh                    # ~85 MB, pinned by SHA-256
./scripts/build-apk.sh
```

The APK lands in `android/app/build/outputs/apk/debug/` and is copied to `dist/`. There is one APK per ABI: `arm64-v8a` for phones, `x86_64` for emulators.

Install it over USB:

```bash
adb install -r dist/app-arm64-v8a-debug.apk
```

Open the app, finish the two-step setup, and the main screen shows a 20-digit **line number**. That number is the ntfy topic. Keep it private.

> The release build type is signed with the debug key on purpose: this is a proof of concept that installs anywhere without a signing setup. Replace the signing config before shipping anything real.

## Sending a call

The script needs Python 3 and nothing else, unless you use encryption.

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
| `say --session ID` | Speaks another line into the call that is already open |
| `end --session ID` | Hangs the call up |
| `voicemail` | Drops a message into the voicemail menu without ringing |

Options: `--topic` (or `NTFY_TOPIC`), `--key` (or `NTFY_KEY`), `--server` (default `https://ntfy.sh`), `--name`, `--about`/`--summary` (90 characters), `--avatar`/`--image` (public http(s) PNG, 3 MB cap), `--priority` (`min`…`urgent` or 1–5), `--session`, `--plain`, `--dry-run`, `--decrypt`.

The script checks the avatar URL before sending: an unreachable URL, a non-image, a local path or an oversized file is refused, because the phone downloads the picture itself.

Exit codes: `0` sent, `3` a required call detail is missing or the avatar is unusable, `4` no topic / no text / bad value / missing crypto library, `5` network failure.

### Testing without a phone

`python/ntfy-stub.py` is a tiny ntfy-compatible server (poll + publish) for local runs:

```bash
python3 python/ntfy-stub.py 8099 &
python3 python/ntfy-phone.py call --server http://localhost:8099 --topic 12345678901234567890 \
  --name Test --about "Local test" --avatar https://example.com/a.png "Hello from the stub"
```

## Encryption

Encryption is optional and off until a key is set. It is end-to-end between the sender and the phone: the relay stores and serves ciphertext only.

**On the phone:** Settings → Privacy → Call encryption → *New key*, then *Save and copy key*. The key goes to the clipboard.

**In the agent:** pass the same key.

```bash
python3 python/ntfy-phone.py call --topic 12345678901234567890 \
  --key "the-same-key-you-saved" "Encrypted hello" \
  --name "Buffy" --about "Testing encryption" --avatar https://example.com/buffy.png
```

```
CALL_SENT id=AbC123 session=6f1c... name=Buffy priority=default chars=15 sealed=aes-256-gcm
```

- Cipher: **AES-256-GCM**, 12-byte random IV per message, 128-bit tag. The plaintext is the whole envelope, so the caller name, the reason, the photo URL, the spoken text and the session id are all inside the seal.
- Key derivation: **PBKDF2-HMAC-SHA256**, 120 000 iterations, 32-byte key, fixed salt `ntfy-phone-v1`. The phone and the script derive the same key from the passphrase.
- When a key is set, the phone also seals the notes it publishes itself (decline, hangup, busy), and uses a neutral notification title so the caller name does not leak.
- A sealed message that the phone cannot open — no key, or a different one — does **not** ring with garbage. It rings once as "Encrypted call" and says the key is missing.
- A wrong key fails the GCM tag check, so a message is never silently mis-decrypted.
- The Python side needs the `cryptography` package: `pip install cryptography`.

What encryption does **not** hide: the topic, the fact that a message was sent, its size and its timing. Use a self-hosted ntfy server over HTTPS if that matters to you.

## Wire format

```jsonc
// call: rings, then speaks "text"
{"v":1,"type":"call","session":"<id>","text":"...",
 "name":"Buffy","about":"Build finished","avatar":"https://.../buffy.png","priority":4}

// speak / hangup: act on the call with that session id
{"v":1,"type":"speak","session":"<id>","text":"One more thing."}
{"v":1,"type":"hangup","session":"<id>"}

// voicemail: no ring, straight into the inbox
{"v":1,"type":"voicemail","session":"<id>","text":"...","name":"Buffy","about":"Deploy done"}

// sealed: the JSON above, encrypted, as the whole message body
{"v":1,"enc":"aes-256-gcm","kdf":"pbkdf2-sha256","iter":120000,
 "salt":"<base64>","iv":"<base64>","data":"<base64 ciphertext+tag>"}
```

`type` is case-insensitive. `name`, `about` (alias `summary`), `avatar` (alias `image`) and `priority` are optional; the app falls back to its local defaults and to the ntfy title. Priority is 1 (min) to 5 (urgent), and the phone's "Ring for" setting filters new calls.

## Limitations

- Proof of concept: debug signing, no release pipeline, no store listing.
- Verified by building and installing on a Samsung device running One UI; no automated UI tests, and the emulator images are not checked in.
- The phone only speaks. There is no reply channel beyond the fire-and-forget notes it publishes.
- One call at a time with a small call-waiting queue; a call kept alive without its screen runs for at most ten minutes.

## Credits

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) by k2-fsa for the on-device TTS runtime.
- Piper `en_US-kristin-medium` (MIT, rhasspy/piper) for the voice and espeak-ng data.
- [ntfy](https://ntfy.sh) for the dead-simple pub/sub relay.
- Material 3 for the design language.

The source is published for reference and personal use. No licence file is included, so the default copyright applies: please open an issue before reusing it in a product.
