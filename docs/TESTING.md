# Testing Ntfy Phone 2.4.0

This file records what was actually executed for version 2.4.0 (versionCode 18) and
what was not. Nothing here is aspirational: if a row says "not run", it was not run.

## Environment

- Linux x86_64 cloud workspace, no physical Android device and no emulator.
- Temurin JDK 17, Gradle 8.11.1 (downloaded and SHA-256 verified by the build script).
- Android SDK platform 36, build-tools 35.0.0.
- Python 3.12; the crypto tests ran in a temporary virtual environment with
  `cryptography` installed.

## Automated tests

Command:

```bash
./scripts/test.sh
```

### Kotlin/JVM unit tests

`gradle testDebugUnitTest` — **58 tests, 58 passed**. They cover:

| Area | Test class |
| --- | --- |
| Topic generation: length, digits, uniqueness | `TopicsTest` |
| Envelope parsing: valid, missing, malformed, oversized, aliases, unknown types, timestamps, tags, legacy plain text | `ProtocolTest` |
| Priorities, title/name/source fallbacks, own-message filtering, acknowledgement JSON | `ProtocolTest` |
| AES-256-GCM round-trip, wrong key, tampered ciphertext, legacy fixed-salt messages, random salt | `CryptoTest` |
| URL scheme, hostnames, IPv4/IPv6 private ranges, IPv4-mapped addresses, image sniffing | `SafeUrlTest` |
| Ring policy per type, priority, quiet hours; labels, per-message voice choice, repeat ceiling | `PolicyTest` |
| Notification ID stability, Java-hash collision resistance, disjoint families, snooze/repeat request codes | `NotificationIdsTest` |

### Python sender tests

`python3 -m unittest discover -s python -v` — **13 tests**: 10 pass and 3 skip under
the system Python, which lacks `cryptography`; **13/13 pass** in the temporary virtual
environment where `cryptography` is installed.

They cover the universal envelope, `text`/`message` and `name`/`title` dual fields, tag
normalisation and cap, timestamp forms, priority names, avatar scheme/credential/private
address rules, AES-GCM round-trip, wrong-key rejection and per-message random salts.

## Sender integration checks

Run against the bundled stub `python/ntfy-stub.py` on `127.0.0.1:8099` (no phone
involved; this tests the HTTP transport and the sender, not the Android UI):

| Check | Command shape | Result |
| --- | --- | --- |
| Publish an alert | `ntfy-phone.py notify --server http://127.0.0.1:8099 --topic … --title …` | `NOTIFICATION_SENT`, exit 0 |
| Publish a call | `ntfy-phone.py call --server … --name Test "Ping"` | `CALL_SENT`, exit 0 |
| Wait for acknowledgement | call with `--wait-ack 20`, ack published 4 s later | `ACKED event=acktest … after=4s`, exit 0 |
| Declined call ends the wait | call with `--wait-ack 20`, `declined` published 4 s later | `DECLINED event=decline-1 … after=4s`, exit 0 |
| Acknowledgement timeout | call with `--wait-ack 2`, no ack | `ACK_TIMEOUT`, exit 6 |
| Sealed envelope | `notify --key secret --dry-run` with `cryptography` | `aes-256-gcm` wrapper with random `salt` and `iv`, exit 0 |
| Missing crypto library | `--key` with plain Python | clear `MISSING_CRYPTO` message, exit 4 |

## Builds

All builds used an ephemeral test keystore in `/tmp`, created only to verify the
release configuration. **The test keystore and its password are not in the repository
and are not release credentials.** A real release must use the owner's own keystore, as
described in the README.

| Build | Command | Result |
| --- | --- | --- |
| Debug APKs (arm64-v8a, x86_64) | `./scripts/build-apk.sh debug` | success; copied to `dist/` |
| Release APKs (arm64-v8a, x86_64) | `gradle assembleRelease` with env signing | success; 59.4 MB / 63.6 MB |
| Release AAB | `gradle bundleRelease` with env signing | success; 76,821,436 bytes in `dist/app-release.aab` |
| Release signature | `apksigner verify --print-certs` on the arm64 release APK | `CN=Build Test, O=XPDevs Test, C=GB` — the supplied key, **not** the Android debug key |
| AAB signature | `keytool -printcert -jarfile` | signed by the same supplied key |
| Lint vital | runs inside `bundleRelease` | passed (this is the release-blocking lint subset, not a full lint run) |

The release build has **no debug-signing fallback**: without credentials,
`scripts/build-apk.sh release|bundle` stops with an explanation and exit code 2, and
Gradle leaves the release unsigned rather than signing it with the debug key.

## 16 KB page-size compatibility

```bash
python3 scripts/check-16kb.py dist/app-release.aab
python3 scripts/check-16kb.py dist/app-arm64-v8a-release.apk
$ANDROID_HOME/build-tools/35.0.0/zipalign -c -P 16 -v 4 dist/app-arm64-v8a-debug.apk
```

| Artifact | Native libraries | ELF `PT_LOAD` alignment | Zip alignment |
| --- | --- | --- | --- |
| Release AAB | 16 | all ≥ 16 384 bytes | checked by Play at packaging |
| Release APK (arm64) | 4 | all ≥ 16 384 bytes | all uncompressed `.so` entries 16 KB aligned |
| Debug APK (arm64) | 4 | all ≥ 16 384 bytes | all uncompressed `.so` entries 16 KB aligned |
| `zipalign -P 16 -c` on the debug APK | — | — | "Verification successful" |

The libraries are sherpa-onnx (`libsherpa-onnx-c-api.so`,
`libsherpa-onnx-cxx-api.so`, `libsherpa-onnx-jni.so`) and ONNX Runtime
(`libonnxruntime.so`), all four ABIs present in the bundle: arm64-v8a, armeabi-v7a,
x86 and x86_64. The AAB result covers all of them.

## What was NOT tested

These are real gaps, not omissions from the report:

- **No Android runtime testing.** No emulator or physical device was available in this
  environment. Android 13, 14, 15 and 16 behaviour was not executed. This includes the
  call screen, Telecom registration, ringing, full-screen intent on the lock screen,
  notification channels, per-type switches, quiet hours, acknowledgement buttons,
  repeat alarms, Doze behaviour, reboot persistence and the settings screens.
- **No instrumentation tests.** There are none in the repository yet.
- **No real ntfy.sh or self-hosted server test.** The sender was exercised against the
  local stub only. Publishing to public ntfy.sh follows its documented API, but was not
  run here.
- **No real avatar download.** The SSRF/redirect/size logic is unit-tested at the URL
  and address level; a live image fetch from a public host was not performed.
- **No Play Console upload.** No listing, data safety form, content rating, review or
  production track was touched.
- **No full lint, dependency-vulnerability scan or reproducible-build byte comparison.**
- **No test of an upgrade over an installed 2.3.2 build.** Settings keys were kept
  backward-compatible in code, but an on-device upgrade was not performed.

## Reproducing

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./scripts/fetch-assets.sh
./scripts/test.sh
./scripts/build-apk.sh debug

# Release verification with your own keystore:
export NTFY_PHONE_KEYSTORE=/secure/ntfy-phone.jks
export NTFY_PHONE_KEYSTORE_PASSWORD=...
export NTFY_PHONE_KEY_ALIAS=...
export NTFY_PHONE_KEY_PASSWORD=...
./scripts/build-aab.sh
python3 scripts/check-16kb.py dist/app-release.aab
```

If you can run an emulator or a device, the highest-value manual checks are: a call
rings and speaks; answering publishes an `ack`; a declined call becomes voicemail;
`alert`/`urgent`/`silent` behave as configured; quiet hours suppress ringing; a repeat
stops when acknowledged; and settings survive a reboot and an app update.
