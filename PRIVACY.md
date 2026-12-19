# Ntfy Phone privacy policy

**Last updated: 6 December 2026**

Ntfy Phone is an Android app made by XPDevs (James Turner, United Kingdom). It turns a
private [ntfy](https://ntfy.sh) topic into notifications, calls and spoken messages on
your phone. This policy describes what the app actually does. The same text is bundled
in the app (Settings → Privacy → Read the privacy policy).

## Summary

- No account, no sign-up, no subscription, no adverts.
- No analytics, no tracking, no crash reporting, no advertising identifier.
- Messages are stored on your phone. XPDevs operates no server and receives nothing.
- ntfy is the transport. On the public ntfy.sh server, anyone who knows your topic can
  read unencrypted messages published to it.
- Encryption is optional and end-to-end between the sender and your phone. It hides
  message contents, not the fact that a message was sent, its size or its timing.
- You can delete everything from **Settings → Privacy → Reset everything**, or by
  uninstalling the app.

## 1. What the app receives

The app polls an ntfy topic for messages. A message can contain a title, a message
body, a notification type, a priority, a caller name, a short description, an image
URL, a voice preference, tags, an event time and an event id. The app also reads the
topic name and the server address you configured.

There is no account and no identity beyond the topic. Nothing is sent to XPDevs.

The app records no audio. A call is two-way only after it is answered: while the
call is listening, the app opens the microphone and Android's speech recognition
turns your speech into text. Where Android offers an on-device recogniser (Android
12 and later with one installed), the app asks for that one and the audio stays on
the phone. Otherwise the phone's default speech service may send audio to its
provider under that provider's own privacy policy. The microphone is closed while
the AI's reply is read out, while Mute is on, and while the AI is thinking. The
app keeps only the transcript text, never the audio. Your words are sent to your AI
as a `talk` message over the same ntfy topic as every other message, so the same
encryption and server visibility in this policy apply to them.

## 2. How messages travel

Messages travel through the ntfy server you choose.

- The default is the public server at `ntfy.sh`, run by the ntfy project, not by
  XPDevs. On that server, anyone who knows or guesses the topic can publish to it and
  can read everything published to it unless the message is encrypted.
- A self-hosted or custom ntfy server is supported. The server operator is whoever runs
  it; that operator can see unencrypted messages and connection metadata.
- Plain HTTP is unencrypted on the network. Android permits cleartext only to
  `localhost`, `127.0.0.1` and the emulator host `10.0.2.2`; a `http://` LAN or remote
  server is blocked by the platform. The app warns you whenever the configured server
  uses `http://`.

The topic name is a bearer secret. If someone learns it, they can send notifications to
your phone and, on a public server, read unencrypted messages sent to it. Treat it like
a password. The app generates it with `SecureRandom` and does not write it to logs.

## 3. What encryption protects

When a call key is set on both ends, the entire message envelope is sealed with
AES-256-GCM before it is published. The key is derived from your passphrase with
PBKDF2-HMAC-SHA256 (120 000 iterations) and a fresh random 16-byte salt per message;
every sealed message carries its own salt, IV and authentication tag. The phone also
seals the acknowledgements and closing notes it publishes.

Encryption protects: the title, message, caller name, description, image URL, tags,
event id and session id inside the message.

Encryption does **not** protect: the topic name, the server address, the fact that a
message was sent, its approximate size, its timing, your IP address as seen by the
server, or the image file if a message contains an avatar URL (the phone downloads that
image directly from the URL's host, which sees your IP address and the request).

A message sealed with a key this phone does not have does not ring with garbage: it
appears once as "Encrypted call" and says the key is missing. A wrong key fails the GCM
authentication check and is rejected.

## 4. What is stored on your phone

Everything is in the app's private storage and is not readable by other apps on a
normal Android device:

- settings, including the line number and an optional call key (SharedPreferences);
- call history and transcripts;
- voicemail left by calls that were not answered;
- alert, urgent and silent notifications (up to 200 entries);
- seen message ids, snoozes and pending repeats;
- a small cache of caller images.

Android cloud backup and device-transfer backup are disabled for the app. If you export
call history, the file is written wherever you choose, outside the app.

## 5. Caller images

A sender may include an `https` image URL. The app downloads it only if it is `https`,
only if it resolves to a public address (never a private, loopback, link-local,
multicast, documentation, transition or metadata address), only if the bytes are a real
image, and only up to 3 MB. Redirects are followed at most three times and revalidated
at each hop. The hostname is resolved for validation and again by the platform when it
connects; a DNS server that changes its answer between those lookups could point the
request at a different address (DNS rebinding). The HTTPS certificate must still match
the requested hostname, which makes that impractical, but the check is not a network
sandbox. The image host sees your IP address and a request from Ntfy Phone. Images are
cached on the phone and deleted when the cache is trimmed or the app's data is cleared.

## 6. Acknowledgements

If a sender provides an event id, you can acknowledge a notification. The phone then
publishes a small acknowledgement message on the same ntfy topic, with the same
encryption if a key is set. It contains the event id, the call session when the
notification belongs to a call, a timestamp and the word "acknowledged". It is published only when you acknowledge, answer or
explicitly act on a notification.

## 7. Permissions

- **Notifications**: to show calls and alerts.
- **Internet and network state**: to reach the ntfy server.
- **Foreground service, remote messaging and phone call**: to keep listening when the
  app is closed (if you enable it) and to host an answered call as a self-managed call.
- **Phone call / manage own calls**: to present a notification as a real call through
  Android's Telecom framework. The app does not use the cellular network and cannot
  place ordinary phone calls.
- **Full-screen intent**: to show the call screen over the lock screen on Android 14
  and newer. Without it, calls still ring as notifications.
- **Vibrate, wake lock, audio settings, Bluetooth connect**: to ring, vibrate and route
  call audio.
- **Receive boot completed**: to start listening again after a restart if you asked it
  to.
- **Read your photo library** is not requested. A photo you pick is accessed through
  the system photo picker.

## 8. Analytics and sharing

The app contains no analytics, advertising, tracking, crash-reporting or attribution
SDK. It shares nothing with XPDevs. It does not sell or share data. The only third
parties involved are the ntfy server you configure, any image host a sender points at,
and Google Play if you installed the app from Play (Google's own policies then apply to
the store's data).

## 9. Children

Ntfy Phone is a developer and automation tool, not directed at children, and collects
no personal information about anyone.

## 10. Deletion

**Settings → Privacy → Reset everything** deletes all settings, calls, transcripts,
voicemail, notifications, snoozes, repeats and caller images, and generates a new line
number. Uninstalling the app deletes its private storage as well. Messages already
published to an ntfy server are outside the app's control; delete them from the server
or use a self-hosted server you control.

## 11. Changes and contact

This policy is bundled with the app, so the version you can read matches the version
you installed. Material changes will be noted in the release and in the repository's
`PRIVACY.md`. Questions: open an issue at
[github.com/XPDevs/ntfy-phone](https://github.com/XPDevs/ntfy-phone/issues).
