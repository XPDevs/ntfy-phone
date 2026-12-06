# AGENTS.md

Notes for an AI coding agent (or a human) changing this repository. Read the README first; it describes what the app does and how a message travels.

## Layout

```
android/                     Gradle project, namespace dev.ntfyphone
  app/src/main/java/dev/ntfyphone/
    CallService.kt           the line: polls ntfy, turns messages into calls, owns the session
    NtfyConnectionService.kt self-managed Telecom connection(s), ring/answer/end
    IncomingCallActivity.kt  the call screen (ringing, speaking, controls, teardown)
    CallBackground.kt        answered call with no screen (up to 10 minutes)
    CallAudio.kt             audio mode, routes, SCO, focus
    RingController.kt        ringtone/vibration, quiet-hours aware
    Protocol.kt              the wire format: parse envelopes, build replies
    Crypto.kt                optional AES-256-GCM envelope sealing
    Prefs.kt                 all local settings (SharedPreferences, one file)
    Ntfy.kt                  tiny poll/publish client, no SDK
    MainActivity.kt          home, line number, listening switch, history/voicemail entry
    SettingsActivity.kt      four tabs: Line, Calls, Voice, Privacy
    Speech.kt / NeuralVoice.kt  speech cleanup, Android TTS, on-device Piper voice
    History.kt / Voicemail.kt / Notifs.kt / CallerImage.kt / QuietHours.kt / Snooze.kt
  app/src/main/res/          layouts, drawables, theme, strings
python/ntfy-phone.py         the sender agents use; must stay wire-compatible
python/ntfy-stub.py          local ntfy stand-in for testing
scripts/                     fetch-assets.sh (pinned downloads), build-apk.sh
```

## Build and check

```bash
export ANDROID_HOME=/path/to/android-sdk
./scripts/fetch-assets.sh     # only needed once per clone
./scripts/build-apk.sh
```

- `scripts/build-apk.sh` downloads Gradle 8.11.1 into `~/.cache/ntfy-phone` and verifies it by SHA-256; there is no committed wrapper.
- `app/libs/sherpa-onnx-1.13.8.aar` and `app/src/main/assets/tts/kristin/` are gitignored and produced by `fetch-assets.sh`. Never commit them.
- There are no unit tests and no instrumentation tests. The check for a change is a successful `assembleDebug` plus, where possible, running the app on a device. Say plainly when something was only compiled and not run.
- Swift iteration: the whole build takes about 30 seconds from warm caches.

## Conventions

- Kotlin, no third-party libraries beyond AndroidX, Material 3 and the bundled sherpa-onnx AAR. Do not add a dependency for something the platform already does (crypto uses `javax.crypto`, HTTP uses `HttpURLConnection`, JSON uses `org.json`).
- UI text is written inline in the layouts, in plain, calm English. There is no string resource catalogue and no localisation; match the existing tone instead of adding `strings.xml` entries.
- Dark mint palette with pink reserved for destructive actions (End call, Decline, Reset everything). Shared widget styles live in `res/values/themes.xml` (`Widget.NtfyPhone.TextField`, `Widget.NtfyPhone.Slider`).
- Touch targets are at least 48 dp. Comments explain *why*, not *what*.
- `Prefs` is the only place settings are read or written. Add a key there, not ad hoc in an activity.

## Protocol and encryption are contracts

Two things must not drift, because the Python sender and the app are released independently:

1. **Envelope shape.** `python/ntfy-phone.py`, `Protocol.kt` and the README "Wire format" section describe the same JSON. Adding an optional field is fine; changing or removing one is not. Unknown fields are ignored, plain-text bodies must keep ringing, and `reply`/`from:<device>` tags mean "the phone's own message, ignore it".
2. **Crypto.** `Crypto.kt` and `seal()` in the Python script must produce byte-compatible messages: AES-256-GCM, 12-byte IV, 128-bit tag, PBKDF2-HMAC-SHA256 with 120 000 iterations and the salt `ntfy-phone-v1`, base64 (no wrap) in the wrapper `{v,enc,kdf,iter,salt,iv,data}`. If you change any of those, change both sides and the README in the same commit, and verify a Python-sealed message opens on the phone.

## Never commit

- A real line number (topic), call key, avatar of a real person, or anything from a private file. The repo is public.
- `android/local.properties`, `.gradle/`, `build/`, `app/build/`, APKs, the AAR, the voice assets, `__pycache__/`.
- Generated screenshots of a real phone with real names or topics in them.

## Versioning

`android/app/build.gradle.kts` holds the single version source: bump `versionCode` by one and `versionName` for every build that ships. The About screen reads it from `PackageInfo`; never hardcode a version in a layout.

## Known rough edges

- Hang-up and Telecom teardown are the fragile area: a connection, the audio mode and the foreground service all have to end together. `NtfyConnectionService` tracks every live connection; `CallService.dropCall` cleans up even when a screen is attached. Keep those invariants.
- The app reads messages by polling. Anything that assumes a long-lived stream does not fit.
