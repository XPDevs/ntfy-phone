# Ntfy Phone 2.4.0 - Android 16 emulator screenshots

Screenshots of every screen of Ntfy Phone 2.4.0, taken on an Android 16 (API 36) x86_64 emulator
(1080x2400, 420 dpi) from a local debug build of the source at commit `b204f16`.

Test setup: the app was pointed at a local ntfy-compatible stub server on the host
(`python/ntfy-stub.py`, shown as `http://10.0.2.2:8099` in Settings > Line). Calls, voicemail and
notifications were sent with `python/ntfy-phone.py`. All names, messages and the line key are
test data.

| # | Screen | File |
|---|--------|------|
| 01 | Onboarding: welcome | `01-onboarding-welcome.png` |
| 02 | Onboarding: line (server and topic) | `02-onboarding-line.png` |
| 03 | Onboarding: stay reachable (notifications, permissions, battery) | `03-onboarding-stay-reachable.png` |
| 04 | Home: listening, empty state (default `https://ntfy.sh` server) | `04-home-listening.png` |
| 05 | Home: listening on the local test server, with call, voicemail and notification counts | `05-home-calls-and-alerts.png` |
| 06 | Incoming call: ringing | `06-incoming-call.png` |
| 07 | Call: playing the message with on-device neural TTS | `07-call-playing-message.png` |
| 08 | History: call list | `08-call-history.png` |
| 09 | Transcript: call transcript | `09-call-transcript.png` |
| 10 | Voicemail: list | `10-voicemail.png` |
| 11 | Notifications: alert, urgent and silent | `11-notifications.png` |
| 12 | Settings: Line | `12-settings-line.png` |
| 13 | Settings: Calls | `13-settings-calls.png` |
| 14 | Settings: Voice | `14-settings-voice.png` |
| 15 | Settings: Privacy | `15-settings-privacy.png` |
| 16 | Privacy policy | `16-privacy-policy.png` |
| 17 | About | `17-about.png` |
| 18 | App lock | `18-app-lock.png` |
