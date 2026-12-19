# AGENTS.md

Notes for an AI coding agent (or a human) changing this repository. Read the README
first; it describes what the app does and how a message travels.

## Layout

```
android/                     Gradle project, namespace dev.ntfyphone
  app/src/main/java/dev/ntfyphone/
    CallService.kt           the line: polls ntfy, routes types, owns calls and repeats
    NtfyConnectionService.kt self-managed Telecom connection(s), ring/answer/end
    IncomingCallActivity.kt  the call screen (ringing, speaking, acknowledge, teardown)
    CallBackground.kt        answered call with no screen (up to 10 minutes)
    CallAudio.kt             audio mode, routes, SCO, focus
    RingController.kt        ringtone/vibration, quiet-hours aware
    Protocol.kt              the wire format: parse v2/v1 envelopes, limits, ack JSON
    Crypto.kt                optional AES-256-GCM sealing, random salt per message
    Topics.kt                SecureRandom topic generation
    Prefs.kt                 all local settings (SharedPreferences, one file)
    Ntfy.kt                  tiny poll/publish client, no SDK
    MainActivity.kt          home, line number, listening switch, history/notifications
    SettingsActivity.kt      Line, Calls, Voice, Privacy tabs
    NotificationsActivity.kt alert/urgent/silent inbox
    PrivacyActivity.kt       bundled privacy policy
    NotificationLog.kt       local notification records (up to 200)
    Repeats.kt / Ack.kt      bounded repeat alarms and acknowledgement publishing
    AckReceiver.kt / RepeatReceiver.kt / DismissReceiver.kt  local broadcast receivers
    RingPolicy.kt            per-type ring switches, priority, quiet hours
    VoiceChoice.kt           per-message voice preference
    Speech.kt / NeuralVoice.kt  speech cleanup, Android TTS, on-device Piper voice
    History.kt / Voicemail.kt / Notifs.kt / CallerImage.kt / SafeUrl.kt
  app/src/main/res/          layouts, drawables, theme, strings, raw policy
  app/src/test/java/dev/ntfyphone/   JVM unit tests
python/ntfy-phone.py         the sender agents use; must stay wire-compatible
python/ntfy-stub.py          local ntfy stand-in for testing (raw and JSON publish)
python/test_ntfy_phone.py    sender tests
examples/                    Bash, Python, JS, C, GitHub Actions, HA, Node-RED, n8n, REST
scripts/                     fetch-assets, build-apk, build-aab, check-16kb, test
docs/TESTING.md              what was actually run, and what was not
docs/PLAY_DATA_SAFETY.md     behaviour mapped to the Play form (not submitted)
PRIVACY.md                   publishable policy, mirrored in res/raw
THIRD_PARTY_NOTICES.md       bundled components and licences
```

## Build and check

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./scripts/fetch-assets.sh     # only needed once per clone
./scripts/test.sh             # 58 JVM tests + 13 Python tests
./scripts/build-apk.sh debug  # debug APKs into dist/
```

- `scripts/build-apk.sh` downloads Gradle 8.11.1 into `~/.cache/ntfy-phone` and verifies
  it by SHA-256; there is no committed wrapper. `release` and `bundle` require signing
  credentials and never fall back to the debug key.
- `app/libs/sherpa-onnx-1.13.8.aar` and `app/src/main/assets/tts/kristin/` are
  gitignored and produced by `fetch-assets.sh`. Never commit them.
- JVM unit tests live in `app/src/test`; they use `org.json` and JUnit only. There are
  no instrumentation tests. A change should at least keep `testDebugUnitTest` and
  `assembleDebug` green. Say plainly when something was only compiled and not run.
- No emulator or device is available in the usual cloud build environment. Do not
  claim Android UI behaviour was tested unless it actually was.

## Conventions

- Kotlin, no third-party libraries beyond AndroidX, Material 3 and the bundled
  sherpa-onnx AAR. Do not add a dependency for something the platform already does
  (crypto uses `javax.crypto`, HTTP uses `HttpURLConnection`, JSON uses `org.json`,
  Base64 uses `java.util.Base64`).
- UI text is written inline in the layouts, in plain, calm English. There is no string
  resource catalogue and no localisation; match the existing tone instead of adding
  `strings.xml` entries.
- Dark ink surfaces with one mint accent (`accent`). The call screen uses fixed call
  colours: red (`call_red`) ends or declines a call, green (`call_green`) answers one,
  and the middle of the screen stays empty between the clock and the controls. Shared
  widget and text styles live in `res/values/themes.xml` (`Widget.NtfyPhone.TextField`,
  `Widget.NtfyPhone.Slider`, `Text.CallClock`, `Text.CallName`, ...).
- Touch targets are at least 48 dp. Comments explain *why*, not *what*.
- `Prefs` is the only place settings are read or written. Add a key there, not ad hoc in
  an activity. Keep old keys and defaults so an upgrade keeps the user's settings.
- New network or file input is hostile input: cap its size, validate it, and fail
  quietly. Follow `Protocol`, `SafeUrl` and `CallerImage`.

## Protocol and encryption are contracts

Two things must not drift, because the Python sender and the app are released
independently:

1. **Envelope shape.** `python/ntfy-phone.py`, `Protocol.kt` and the README "universal
   notification API" section describe the same JSON. Adding an optional field is fine;
   changing or removing one is not. Write both `message` and `text`, and both `title`
   and `name` for calls, so older apps still work. Unknown fields are ignored, plain
   text must keep ringing, and `reply`/`ack`/`from:<device>` tags mean "the phone's own
   message, ignore it". Types are `call`, `alert`, `urgent`, `silent`, plus `speak`,
   `hangup`, `voicemail` and `ack`, and the two-way call set `dial`, `answer`, `talk`
   and `missed`. `answer` accepts a `dial` (its text is an optional greeting), `talk`
   carries one transcribed user line, and `missed` reports a call that nobody answered
   on either side.
2. **Crypto.** `Crypto.kt` and `seal()` in the Python script must stay byte-compatible:
   AES-256-GCM, 12-byte IV, 128-bit tag, PBKDF2-HMAC-SHA256 with 120 000 iterations,
   a random 16-byte salt per message, base64 (no wrap) in
   `{v,enc,kdf,iter,salt,iv,data}`. The fixed salt `ntfy-phone-v1` is accepted for
   legacy messages only; keep that path. If you change any of this, change both sides,
   the README and `CryptoTest` in the same commit, and verify a Python-sealed message
   opens in `CryptoTest`/on a device.

Acknowledgement is an `ack` envelope published on the same topic. It must include the
sender's `id`/`session` so the sender can match it. Do not add a callback URL or a
credential for this.

## Never commit

- A real line number (topic), call key, avatar of a real person, or anything from a
  private file. The repo is public.
- `android/local.properties`, `keystore.properties`, `.gradle/`, `build/`,
  `app/build/`, APKs, AABs, the AAR, the voice assets, `__pycache__/`, `dist/`.
- Generated screenshots of a real phone with real names or topics in them.

## Versioning

`android/app/build.gradle.kts` holds the single version source: bump `versionCode` by
one and `versionName` for every build that ships. The About screen reads it from
`PackageInfo`; never hardcode a version in a layout.

## Known rough edges

- Hang-up and Telecom teardown are the fragile area: a connection, the audio mode and
  the foreground service all have to end together. `NtfyConnectionService` tracks every
  live connection; `CallService.dropCall` cleans up even when a screen is attached.
  Keep those invariants.
- Two-way calls have one turn at a time in `IncomingCallActivity`: listening (mic
  open), thinking (`talk` sent, mic closed), speaking (reply read out, mic closed).
  Never start `VoiceInput` outside the listening turn, while muted, or before the
  call is answered. `CallBackground` has no screen, so a handed-off call is one-way
  until the call screen is reopened.
- The app reads messages by polling. Anything that assumes a long-lived stream does not
  fit.
- Repeats are alarm-backed and best-effort under Doze. `Repeats.MAX_REPEATS` is the
  hard ceiling; do not add an unbounded repeat path.
- The full-screen intent permission is user-granted on Android 14+. Always keep the
  notification fallback working when it is refused.
