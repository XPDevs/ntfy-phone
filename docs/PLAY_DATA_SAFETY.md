# Google Play Data Safety — behaviour map

This document maps what Ntfy Phone actually does to the questions in the Play Console
Data Safety form. It is a drafting aid for the release owner. **No form has been
submitted**, no Play listing exists, and nothing here is a claim of Play approval.

## Does the app collect or share user data?

**No**, in the Play sense of collection (transmission off the device to the developer or
a third party chosen by the developer).

Ntfy Phone has no developer backend. It polls an ntfy server that the user configures
and stores messages locally. XPDevs receives nothing: no account, no identifier, no
analytics, no crash reports, no advertising ID.

The user-chosen ntfy server is a third-party service the **user** configures. Google's
definitions treat data sent to a service the user chooses, at the user's direction, as
user-initiated rather than developer collection, but the release owner should confirm
this reading with the current Play policy before submitting. The safest honest entry is
"no data collected" with the policy explaining the self-hosted relay.

## Data types the app handles on-device

| Data | Where it comes from | Stored? | Sent anywhere by the app? |
| --- | --- | --- | --- |
| Line number / topic | generated on the device | SharedPreferences | only as the request path to the user's ntfy server |
| Server address | typed by the user | SharedPreferences | the request target |
| Call key | generated or typed by the user | SharedPreferences | never |
| Notification title, message, source, tags, timestamp, event id | incoming ntfy message | history / notification list | an acknowledgement on the same topic, only when the user acts |
| Caller name, description, session id | incoming ntfy message | history / voicemail | sealed replies on the same topic (busy/decline/hangup) |
| Caller image URL | incoming ntfy message | history | the URL is downloaded by the phone from its host |
| Downloaded caller images | the URL above | image cache | no |
| Call transcripts | generated on the device | history | only if the user exports a file |
| Voice recordings | not created | — | — |

## Security practices

- Data is encrypted in transit with HTTPS when the configured server is HTTPS. The app
  warns about `http://` but allows it for local testing.
- Message contents can additionally be end-to-end encrypted with AES-256-GCM and a
  per-message random salt. This is optional and off by default.
- The app does not request the `INTERNET` permission for anything except reaching the
  configured ntfy server and downloading an avatar explicitly included in a message.
- Data is not deletable from a developer server because there is no developer server.
  **Settings → Privacy → Reset everything** deletes all local data; uninstalling also
  removes it.
- The app targets API 36 and declares `remoteMessaging` and `phoneCall` foreground
  service types, matching its actual behaviour.

## Permissions to declare in the listing

| Permission | Why |
| --- | --- |
| `POST_NOTIFICATIONS` | show calls and notifications |
| `USE_FULL_SCREEN_INTENT` | incoming-call screen on Android 14+ |
| `FOREGROUND_SERVICE_REMOTE_MESSAGING` | keep the message listener alive |
| `FOREGROUND_SERVICE_PHONE_CALL` | host an answered call |
| `MANAGE_OWN_CALLS` | self-managed Telecom call |
| `RECEIVE_BOOT_COMPLETED` | resume listening after a restart, if enabled |
| `BLUETOOTH_CONNECT` | route call audio to a headset |
| `RECORD_AUDIO` | two-way calls: microphone while an answered call is listening |
| `VIBRATE`, `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS` | ring, wake, audio routing |

No `SYSTEM_ALERT_WINDOW`, no location, no contacts, no camera, no photo library, no
SMS, no call log. Audio is not collected by the developer: it is transcribed by the
phone's speech recognition service (on-device where available) and only the text is
sent over ntfy, under the user's own topic.

## Full-screen intent declaration

Play restricts `USE_FULL_SCREEN_INTENT` to apps whose core function is calling or
alarms. Ntfy Phone's core function includes incoming calls, but the release owner must
justify it in the Console's permission declaration. If Play refuses it, the app still
works: calls appear as high-priority notifications instead of taking over the screen.
Do not remove the permission solely to pass review without also testing that fallback.

## Data safety answers, in the form's order

1. **Does your app collect or share any of the required user data types?** No.
2. **Is all of the user data collected by your app encrypted in transit?** Not
   applicable. (The app has no collection; HTTPS is used when configured.)
3. **Do you provide a way for users to request that their data be deleted?** Yes:
   Settings → Privacy → Reset everything, and uninstalling the app.
4. **Has your app been independently validated against a global security standard?**
   No.
5. **Families policy / ads / tracking:** not directed at children; no ads; no tracking.

## What is still outstanding

- A hosted, publicly reachable privacy policy URL (the text is in `PRIVACY.md`).
- A Play Console listing, screenshots, feature graphic and content rating.
- The full-screen intent declaration and, if Play requires it, a short demo video.
- A release signed with a Play App Signing key (not the debug key) and an AAB built by
  `scripts/build-aab.sh`.
- Review against current Play policies at submission time. This document reflects the
  app's behaviour as built, not a completed submission.
