# Testing Ntfy Phone 2.5.0

This file records what was actually executed for version 2.5.0 (versionCode 19) and
what was not. Nothing here is aspirational: if a row says "not run", it was not run.

## Environment

- Linux x86_64 cloud workspace with 2 cores and 8 GB RAM.
- Temurin JDK 17, Gradle 8.11.1 (downloaded and SHA-256 verified by the build script).
- Android SDK platform 36, build-tools 35.0.0.
- Headless Android emulator: `google_apis` system image, API 36, x86_64, `-no-audio`.
- Python 3.12 for the agent (`python/ntfy-phone.py serve`) and the local ntfy stub
  (`python/ntfy-stub.py` on port 8099; the app used `http://10.0.2.2:8099`).

## Automated tests

```bash
./scripts/test.sh
```

### Kotlin/JVM unit tests

`gradle testDebugUnitTest` — **60 tests, 60 passed**. New in 2.5.0: the `dial`, `talk`
and `missed` envelope builders, the new known types and parsing of `answer` (its text
as the greeting). Everything from 2.4.0 is still covered:

| Area | Test class |
| --- | --- |
| Topic generation: length, digits, uniqueness | `TopicsTest` |
| Envelope parsing: valid, missing, malformed, oversized, aliases, unknown types, timestamps, tags, legacy plain text | `ProtocolTest` |
| Priorities, title/name/source fallbacks, own-message filtering, acknowledgement JSON | `ProtocolTest` |
| AES-256-GCM round-trip, wrong key, tampered ciphertext, legacy fixed-salt messages, random salt | `CryptoTest` |
| URL scheme, hostnames, IPv4/IPv6 private ranges, IPv4-mapped addresses, image sniffing | `SafeUrlTest` |
| Ring policy per type, priority, quiet hours; labels, per-message voice choice, repeat ceiling | `PolicyTest` |
| Notification ID stability, Java-hash collision resistance, disjoint families, snooze/repeat request codes | `NotificationIdsTest` |

### Python sender and agent tests

`python3 -m unittest discover -s python -v` — **29 tests, OK, 4 skipped** under the
system Python, which lacks `cryptography` (the AES-GCM compatibility tests). They
cover the universal envelope, aliases, tags, timestamps, priorities, avatar URL rules,
the `serve` agent state machine (`dial` → `answer`/`busy`, `talk` → reply via `--exec`,
`hangup`/`declined`/`missed`, ignoring own and other messages) and sealing.

## Emulator checks (2.5.0 debug build, x86_64)

The app was installed on the API 36 emulator, permissions granted (`POST_NOTIFICATIONS`,
`RECORD_AUDIO`, full-screen intent), with the listener running against the stub.

| Check | Result |
| --- | --- |
| Home screen redesign: hero status card, line number, "Call my AI", Start/Stop listening, three count tiles, privacy caption | Seen on screen; counts updated after calls (History, Voicemail) |
| Outgoing call with no agent: calling screen, ringback started, `dial` published | Seen; logcat `dial session=…`, stub held a `dial` envelope |
| Outgoing call timeout (30 s): "No answer" then home | Logcat `outgoing call not answered`, `teardown(unanswered)`; stub held `missed` with text `Missed call from My AI` |
| Outgoing call with `ntfy-phone.py serve --name Buffy --greeting … --exec "sleep 3; tr a-z A-Z"`: `answer` received, name updated to Buffy, greeting spoken by the neural voice, timer running | Seen: name changed, timer `0:03`, state `Listening…`, logcat `answered session=…`, `neural pcm … samples` |
| Speaker button: dialog lists Phone earpiece and Loudspeaker; choosing Loudspeaker updates the label to `Speaker` and highlights the button | Seen; logcat `route=speaker` (Bluetooth and earphones were not available on the emulator) |
| Mute button: label `Muted`, mic-off icon, state line `Muted` | Seen; logcat `mute=true` |
| End call: `hangup` published, agent printed `CALL_ENDED … reason=hangup`, returned home | Seen in stub and agent log |
| Incoming call from `ntfy-phone.py call`: icon, name, `Incoming call`, about line, red Decline left, green Answer right | Seen on screen |
| Incoming call answered: greeting read out, timer running, controls switched to Speaker / End call / Mute | Seen; logcat `accept()`, `neural pcm …` |
| Incoming call declined: `declined` published, voicemail saved | Stub held `declined`; Voicemail tile showed `2 new` after the decline and ring-out tests |
| Incoming call ring-out (45 s): `missed` published, voicemail saved | Logcat `incoming call rang out`, stub held `missed` with text `Missed call from Buffy` |
| Two-way turn loop: listening → transcript → `talk` → thinking → agent reply → spoken reply → listening again | Tested with a temporary debug setting in `VoiceInput` that fed the fixed transcript "what is the weather" (the emulator has no microphone audio). The real agent logged `HEARD` / `REPLIED` four times, the phone published `talk` and the reply was read out (`neural pcm`) each time. The hook was then removed from the source; the final APK was rebuilt and unit-tested after removal. |
| Recogniser fallback | With the hook off, the emulator's on-device recogniser reported error 13 (language pack missing); logcat showed `on-device recogniser error 13, trying the default one` and the default recogniser stayed listening with no error loop |
| Microphone closed while speaking and while muted | By code and by the captured state sequence: `talk sent` immediately followed by `Thinking…`, then `Speaking…`; listening starts again only after `onSpeechDone`. A real microphone recording was not observed (see gaps). |

## What was NOT tested or is limited

- **Real speech recognition audio.** The emulator ran with `-no-audio`, and its
  on-device recogniser had no language pack installed. No real voice was transcribed
  by the app. The loop from transcript to `talk` to reply to listening was exercised
  with the temporary fixed transcript described above; live dictation, partial
  results, silence retries and accuracy on a real phone remain untested.
- **Bluetooth and wired headset routing.** Only earpiece and loudspeaker existed on the
  emulator. The Bluetooth and earphones entries in the Speaker dialog and the wired
  icons/labels were not exercised on hardware.
- **Audible sound.** The emulator had no audio output; the ringback tone and TTS were
  verified from code, state and PCM log lines (`Ringback.start`, `neural pcm …`), not
  by listening.
- **Incoming call notification actions** (Decline from the notification, snooze,
  repeat) were not re-run for 2.5.0.
- **Upgrade over 2.4.0.** The 2.5.0 build was installed fresh after uninstalling 2.4.0;
  preference keys were kept, but an in-place upgrade was not run.
- **Signed release build and AAB.** No signing credentials were available here, so
  only the debug APK was built. The GitHub release for 2.5.0 is a draft without
  release assets.
- **Real ntfy.sh.** All emulator tests used the local stub; public ntfy.sh was not used.
- **Physical devices, Android 8–15, app lock, widget, quick-settings tile** were not
  re-tested for 2.5.0.

## Reproducing

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./scripts/fetch-assets.sh
./scripts/test.sh
./scripts/build-apk.sh debug

# Agent loop against the local stub (from the repository root):
python3 python/ntfy-stub.py 8099 &
python3 python/ntfy-phone.py serve --server http://127.0.0.1:8099 --topic <line> \
  --name "Buffy" --greeting "Hello, how can I help?" --exec "python3 my_agent.py"

# Release with your own keystore:
export NTFY_PHONE_KEYSTORE=/secure/ntfy-phone.jks
export NTFY_PHONE_KEYSTORE_PASSWORD=...
export NTFY_PHONE_KEY_ALIAS=...
export NTFY_PHONE_KEY_PASSWORD=...
./scripts/build-aab.sh
```
