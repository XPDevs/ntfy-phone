#!/usr/bin/env python3
"""Ring the Ntfy Phone app and read a message out loud, or answer when the phone calls.

The phone rings, you answer, the message is spoken. With `serve` the agent also
answers calls the user starts from the phone: it accepts the call, receives each
spoken turn as a `talk` envelope, and replies with `speak` text that the phone
reads out loud. If the phone answers or the user acknowledges a `call`, an
optional `ack` envelope comes back on the same topic; --wait-ack waits for it.

  python3 ntfy-phone.py call --topic CODE "Build finished. Two tests still failing."

  python3 ntfy-phone.py call --topic CODE --key "correct-horse-battery" \\
      "Nightly build failed on main." \\
      --name "Build bot" --about "Nightly build failed on main" \\
      --avatar https://example.com/bot.png --priority high

  echo "long update ..." | python3 ntfy-phone.py call --topic CODE -
  python3 ntfy-phone.py say --topic CODE --session SESSION "One more thing."
  python3 ntfy-phone.py end --topic CODE --session SESSION
  python3 ntfy-phone.py voicemail --topic CODE "The deploy finished."

  # A standard notification, an urgent one, or a silent stored note.
  python3 ntfy-phone.py notify --topic CODE --type alert \
      --title "Deploy finished" --source ci "Version 42 is live."
  python3 ntfy-phone.py notify --topic CODE --type urgent \
      --title "Disk almost full" "sda1 is at 94%."

  # Wait for the phone to acknowledge it (and print ACKED, or exit 6).
  python3 ntfy-phone.py call --topic CODE --wait-ack 90 "Please confirm."

  # Answer the user's calls from the phone and reply with a command's output.
  python3 ntfy-phone.py serve --topic CODE --name "Buffy" \\
      --greeting "Hello, how can I help?" --exec "python3 my_agent.py"

Wire format
-----------
The ntfy message body is a JSON object. The app reads version 2 (universal) and
version 1 (original call) envelopes. The universal fields are additive:

  {"v":2,"type":"call","session":"<id>","id":"<event id>",
   "title":"Build bot","name":"Build bot","message":"...","text":"...",
   "about":"Nightly build failed","avatar":"https://example.com/bot.png",
   "priority":4,"source":"ci","tags":["deploy"],"timestamp":1765000000000,
   "voice":"neural"}

  {"v":2,"type":"alert","title":"Deploy finished","message":"..."}
  {"v":2,"type":"urgent","title":"Disk almost full","message":"..."}
  {"v":2,"type":"silent","title":"Nightly report","message":"..."}
  {"v":1,"type":"speak", "session":"<id>","text":"..."}
  {"v":1,"type":"hangup","session":"<id>"}
  {"v":1,"type":"voicemail","session":"<id>","text":"..."}

Two-way calls add four envelope types on the same topic:

  {"v":2,"type":"dial","session":"<id>","id":"<id>","name":"<phone name>",
   "title":"<phone name>","text":"<phone name> is calling","message":"..."}
  {"v":2,"type":"answer","session":"<id>","name":"<agent>","title":"<agent>",
   "about":"...","text":"<optional greeting>","message":"<optional greeting>"}
  {"v":2,"type":"talk","session":"<id>","id":"<event id>",
   "text":"<what the user said>","message":"<what the user said>"}
  {"v":2,"type":"missed","session":"<id>","id":"<id>",
   "text":"Missed call from <phone name>","message":"..."}

`dial` is published by the phone when the user calls the agent. The agent
answers with `answer` (or `busy` when it is already on another call) and then
reads each `talk`, the phone's on-device transcript of what the user said. The
agent replies with `speak` text for that session, which the phone reads out
loud; the phone then listens for the next turn. `missed` is published by the
phone when a call is not answered: the agent did not answer a `dial` in time, or
the user missed or declined the agent's call. `declined` and `hangup` are
unchanged.

`message` is the new name for `text`; both are written so an older phone still
reads the message. A `voicemail`, `silent` or `alert` that does not ring is kept
in the phone's history (voicemail has its own inbox; alerts and silent notes have
a Notifications screen). A call that is declined or rings out is kept as
voicemail, so a message is not lost when nobody can answer.

`type` is case-insensitive. `session` is any string chosen by the caller; the app
ignores speak/hangup for a session it does not have open. A plain text body (or
JSON without "type") still rings, with the body spoken verbatim.

Acknowledgement
---------------
When the phone acknowledges a notification it publishes an `ack` envelope on the
same topic:

  {"v":2,"type":"ack","id":"<event id>","session":"<id>",
   "timestamp":1765000000000,"text":"acknowledged"}

Because the answer travels on the topic that carried the notification, no
callback endpoint or credential is needed. `--wait-ack SECONDS` polls the topic
after publishing and prints `ACKED` when it arrives (or `DECLINED`, `HUNG_UP`,
`MISSED`); it exits 6 on timeout.

Serving two-way calls
---------------------
`serve` polls the topic and answers the user's calls:

  python3 ntfy-phone.py serve --topic CODE --name "Buffy" \\
      --greeting "Hello, how can I help?" --exec "python3 my_agent.py"

On a `dial` it publishes `answer` (with the name, the short `--about` line and
the optional greeting the phone reads first) and prints `INCOMING_CALL` and
`ANSWERED`. While another call is active it publishes `busy` instead. For each
`talk` from the active session it prints `HEARD`; with `--exec` it runs
`/bin/sh -c CMD` with the user's text on stdin and in `NTFY_USER_TEXT` (and the
session in `NTFY_SESSION`), and publishes the command's stdout as `speak`, so
the phone reads it out loud. Without `--exec` it only prints `HEARD` and the
agent can reply from another process with `say --session`. `hangup`, `declined`
and `missed` end the call and print `CALL_ENDED` (or `MISSED` when no call was
active). `--once` exits after the first answered call ends; `--timeout SECONDS`
stops after that many seconds.

Encryption
----------
With `--key` (or NTFY_KEY) the whole envelope is sealed with AES-256-GCM before
it is published, so the ntfy relay only sees ciphertext:

  {"v":1,"enc":"aes-256-gcm","kdf":"pbkdf2-sha256","iter":120000,
   "salt":"<base64>","iv":"<base64>","data":"<base64 ciphertext+tag>"}

The key is stretched with PBKDF2-HMAC-SHA256 (120000 iterations) using a fresh
16-byte random salt per message; the salt travels in the wrapper and the phone
derives the same key. Messages from older versions that used the fixed
`ntfy-phone-v1` salt still open. This needs the `cryptography` package:

  pip install cryptography

Without a key nothing is sealed and the relay can read the call, exactly as
before. Never publish a real key in a repository or a screenshot.

Needs the topic code from the app's main screen (--topic or NTFY_TOPIC).
With none it exits 4 and says what to ask for, so a code is never guessed.

Exit codes: 0 sent, 3 a call detail is missing or the avatar is unusable,
4 no topic/no text/bad value/missing crypto library, 5 network failure,
6 no acknowledgement arrived within --wait-ack.
"""

import argparse
import base64
import ipaddress
import json
import os
import re
import secrets
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

AGENT = "Agent"
ABOUT_MAX = 90  # the app's "What is the call about?" line is 90 characters
AVATAR_CAP = 3 * 1024 * 1024  # the app refuses avatars over 3 MB
SEALED_TITLE = "Ntfy Phone"  # a sealed call must not leak the caller name

# Must match Crypto.kt on the phone.
ENC = "aes-256-gcm"
KDF = "pbkdf2-sha256"
KDF_ITERATIONS = 120_000
SALT = b"ntfy-phone-v1"  # legacy only: new messages carry a random salt
SALT_BYTES = 16
TAG_BYTES = 16
NOTIFY_TYPES = {"alert", "urgent", "silent"}
# wait_for_ack stops on any of these: a decision, a hangup or a missed call.
WAIT_TERMINAL_TYPES = ("ack", "declined", "hangup", "missed")
# A model turn can be slow, but not forever.
EXEC_TIMEOUT_SECONDS = 300
SERVE_POLL_SECONDS = 1.5

PRIORITIES = {
    "min": 1,
    "low": 2,
    "default": 3,
    "normal": 3,
    "high": 4,
    "urgent": 5,
    "max": 5,
}


class MissingCrypto(Exception):
    """The cryptography package is not installed."""


def b64(raw):
    return base64.b64encode(raw).decode("ascii")


def seal(plain, key):
    """Seal one envelope the way the phone expects to read it."""
    try:
        from cryptography.hazmat.primitives import hashes
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
    except ImportError:
        raise MissingCrypto

    # A fresh random salt per message: identical messages never produce the same
    # ciphertext, and the salt travels in the wrapper so the phone can derive the key.
    salt = os.urandom(SALT_BYTES)
    kdf = PBKDF2HMAC(
        algorithm=hashes.SHA256(),
        length=32,
        salt=salt,
        iterations=KDF_ITERATIONS,
    )
    iv = os.urandom(12)
    ciphertext = AESGCM(kdf.derive(key.encode("utf-8"))).encrypt(
        iv, plain.encode("utf-8"), None
    )
    return json.dumps(
        {
            "v": 1,
            "enc": ENC,
            "kdf": KDF,
            "iter": KDF_ITERATIONS,
            "salt": b64(salt),
            "iv": b64(iv),
            "data": b64(ciphertext),
        },
        separators=(",", ":"),
    )


def open_sealed(body, key):
    """The plaintext of a sealed body, or None. Used by --decrypt and tests."""
    try:
        from cryptography.hazmat.primitives import hashes
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
    except ImportError:
        raise MissingCrypto

    wrapper = json.loads(body)
    salt = base64.b64decode(wrapper.get("salt") or b64(SALT))
    iterations = int(wrapper.get("iter") or KDF_ITERATIONS)
    kdf = PBKDF2HMAC(
        algorithm=hashes.SHA256(),
        length=32,
        salt=salt,
        iterations=iterations,
    )
    iv = base64.b64decode(wrapper["iv"])
    data = base64.b64decode(wrapper["data"])
    return AESGCM(kdf.derive(key.encode("utf-8"))).decrypt(iv, data, None).decode(
        "utf-8"
    )


def envelope(
    kind,
    text="",
    session=None,
    name=None,
    about=None,
    avatar=None,
    priority=None,
    source=None,
    tags=None,
    event_id=None,
    timestamp=None,
    voice=None,
    title=None,
):
    """The exact object the app parses out of the ntfy message body.

    The universal fields and the original v1 fields are both written: an older
    copy of the app ignores what it does not know and still reads the message.
    """
    obj = {"v": 2, "type": kind}
    if session:
        obj["session"] = session
    if title or name:
        obj["title"] = (title or name)[:120]
    if name:
        obj["name"] = name
    if about:
        obj["about"] = about
    if avatar:
        obj["avatar"] = avatar
    if priority is not None:
        obj["priority"] = priority
    if source:
        obj["source"] = source
    if tags:
        # ntfy uses a leading # for display; the app stores bare labels.
        obj["tags"] = [str(tag).strip().lstrip("#") for tag in tags if str(tag).strip()][:8]
    if event_id:
        obj["id"] = event_id
    if timestamp:
        obj["timestamp"] = timestamp
    if voice:
        obj["voice"] = voice
    if text:
        obj["text"] = text
        obj["message"] = text
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


def timestamp_value(value):
    """Epoch seconds, epoch milliseconds or an ISO-8601 string; the app accepts all."""
    if value is None:
        return None
    text = str(value).strip()
    if not text:
        return None
    if text.isdigit():
        return int(text)
    return text


def wait_for_ack(server, topic, since_id, event_id, session, key, timeout):
    """Poll the topic for the phone's ack envelope. Returns (envelope, seconds)."""
    started = time.time()
    deadline = started + timeout
    cursor = since_id or "10m"
    quoted_topic = urllib.parse.quote(topic, safe="")
    while time.time() < deadline:
        url = (
            f"{server}/{quoted_topic}/json?poll=1&since="
            + urllib.parse.quote(cursor, safe="")
        )
        request = urllib.request.Request(
            url,
            headers={"Accept": "application/x-ndjson", "User-Agent": "ntfy-phone/2.4"},
        )
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                for raw in response:
                    line = raw.decode("utf-8", "replace").strip()
                    if not line:
                        continue
                    try:
                        item = json.loads(line)
                    except ValueError:
                        continue
                    if item.get("event") != "message":
                        continue
                    message_id = item.get("id") or ""
                    if message_id:
                        cursor = message_id
                    body = item.get("message") or ""
                    if key:
                        try:
                            body = open_sealed(body, key)
                        except MissingCrypto:
                            raise
                        except Exception:
                            continue
                    try:
                        env = json.loads(body)
                    except ValueError:
                        continue
                    # A decision ends the wait: acknowledged, declined, missed, or
                    # the call was hung up. A hangup or a missed call is not a
                    # positive ack, but it is a result the sender should not have to
                    # wait out the timeout for.
                    if env.get("type") not in WAIT_TERMINAL_TYPES:
                        continue
                    if (event_id and env.get("id") == event_id) or (
                        session and env.get("session") == session
                    ):
                        return env, time.time() - started
        except MissingCrypto:
            raise
        except Exception:
            pass
        time.sleep(2)
    return None, time.time() - started


def parse_priority(value):
    if value is None:
        return None
    key = str(value).strip().lower()
    if key in PRIORITIES:
        return PRIORITIES[key]
    if key.isdigit() and 1 <= int(key) <= 5:
        return int(key)
    sys.stderr.write(
        f"BAD_PRIORITY: {value!r}. Use min, low, default, high, urgent or 1-5.\n"
    )
    return False


def looks_local(path):
    low = path.lower()
    return (
        low.startswith(("file:", "/", "./", "../", "~", "\\"))
        or bool(re.match(r"^[a-z]:[\\/]", low))
    )


BLOCKED_AVATAR_NAMES = {
    "localhost",
    "localhost.localdomain",
    "metadata.google.internal",
}
BLOCKED_AVATAR_SUFFIXES = (
    ".localhost",
    ".local",
    ".localdomain",
    ".internal",
    ".home.arpa",
    ".in-addr.arpa",
    ".ip6.arpa",
)


def blocked_avatar_address(ip):
    """True for addresses a public avatar must never resolve to."""
    if ip.version == 6:
        if ip.ipv4_mapped is not None:
            return blocked_avatar_address(ip.ipv4_mapped)
        packed = ip.packed
        # NAT64, 6to4, Teredo, ORCHID and discard-only ranges can reach IPv4.
        if packed[:2] == b"\x20\x02":
            return True
        if packed[:4] == b"\x20\x01\x00\x00":
            return True
        if packed[:4] == b"\x00\x64\xff\x9b":
            return True
        if packed[:8] == b"\x01\x00\x00\x00\x00\x00\x00\x00":
            return True
    return not ip.is_global


def validate_avatar_url(url, resolve=True):
    """Return an error string, or None when this is a public https image URL.

    The phone applies the same rules, but the sender is often an agent inside a
    server, so it must not be tricked into probing loopback or a cloud metadata IP.
    DNS is checked here and resolved again by the connection; the HTTPS certificate
    still has to match the requested host, as with the phone. As on the phone, a DNS
    server that changes its answer between those lookups leaves a narrow rebinding
    window, disclosed in PRIVACY.md for the app and accepted here for the same reason.
    """
    if looks_local(url):
        return (
            "AVATAR_LOCAL: that is a file on this computer. The phone downloads the photo "
            "itself, so pass a public https image URL (a PNG), not a local path."
        )
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme.lower() != "https" or not parsed.hostname:
        return "AVATAR_SCHEME: --avatar must be a public https URL to a PNG image."
    if parsed.username or parsed.password:
        return "AVATAR_URL: --avatar must not contain a username or password."
    host = parsed.hostname.rstrip(".").lower()
    if host in BLOCKED_AVATAR_NAMES or host.endswith(BLOCKED_AVATAR_SUFFIXES):
        return "AVATAR_PRIVATE: that is a local host name; the phone will not fetch it."
    if not resolve:
        return None
    try:
        infos = socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)
    except OSError as exc:
        return f"AVATAR_UNREACHABLE: {exc}. The phone cannot load it either."
    if not infos:
        return "AVATAR_UNREACHABLE: the host resolved to no addresses."
    for info in infos:
        raw = str(info[4][0]).split("%", 1)[0]
        try:
            ip = ipaddress.ip_address(raw)
        except ValueError:
            return f"AVATAR_PRIVATE: could not understand resolved address {raw!r}."
        if blocked_avatar_address(ip):
            return (
                f"AVATAR_PRIVATE: {host} resolves to {raw}, which is not a public address. "
                "The phone refuses that too."
            )
    return None


class _AvatarError(Exception):
    pass


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


_AVATAR_OPENER = urllib.request.build_opener(_NoRedirect)


def _fetch_avatar(url):
    """Fetch an avatar, validating every redirect target before following it."""
    current = url
    for _ in range(4):
        problem = validate_avatar_url(current)
        if problem:
            raise _AvatarError(problem)
        req = urllib.request.Request(
            current,
            headers={"User-Agent": "ntfy-phone/2.4", "Range": "bytes=0-2047"},
            method="GET",
        )
        try:
            response = _AVATAR_OPENER.open(req, timeout=20)
        except urllib.error.HTTPError as exc:
            if exc.code in (301, 302, 303, 307, 308):
                location = exc.headers.get("Location")
                if not location:
                    raise _AvatarError("AVATAR_REDIRECT: redirect without a Location.")
                current = urllib.parse.urljoin(current, location)
                continue
            raise _AvatarError(
                f"AVATAR_HTTP_{exc.code}: the phone could not download that image URL."
            )
        except urllib.error.URLError as exc:
            raise _AvatarError(
                f"AVATAR_UNREACHABLE: {exc.reason}. The phone cannot load it either."
            )
        with response:
            ctype = (response.headers.get("Content-Type") or "").split(";")[0].strip().lower()
            data = response.read(2048)
            total = None
            crange = response.headers.get("Content-Range") or ""
            if "/" in crange:
                tail = crange.rsplit("/", 1)[1].strip()
                if tail.isdigit():
                    total = int(tail)
            if total is None and not crange and response.headers.get("Content-Length"):
                if response.headers["Content-Length"].strip().isdigit():
                    total = int(response.headers["Content-Length"])
            return ctype, data, total
    raise _AvatarError("AVATAR_REDIRECTS: more than three redirects; the phone stops too.")


def check_avatar(url):
    """Return an error string, or None when the phone can fetch this image."""
    try:
        ctype, data, total = _fetch_avatar(url)
    except _AvatarError as exc:
        return str(exc)

    if not ctype.startswith("image/"):
        return f"AVATAR_NOT_IMAGE: that URL served {ctype or 'no content type'}, not an image."
    if total is not None and total > AVATAR_CAP:
        return f"AVATAR_TOO_BIG: {total} bytes, the app caps avatars at 3 MB."
    if not data.startswith(b"\x89PNG"):
        sys.stderr.write(
            "WARNING: avatar is an image but not a PNG; PNG is what the app is happiest "
            "with. It will still show.\n"
        )
    return None


def publish(server, topic, message, priority, title=AGENT):
    """POST one ntfy message. JSON publish to the server root keeps the body intact."""
    body = {"topic": topic, "message": message, "title": title}
    if priority is not None:
        body["priority"] = priority
    req = urllib.request.Request(
        f"{server}/",
        data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        method="POST",
    )
    req.add_header("Content-Type", "application/json; charset=utf-8")
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            return json.loads(r.read().decode("utf-8") or "{}").get("id")
    except urllib.error.HTTPError as e:
        sys.stderr.write(
            f"PUBLISH_FAILED {e.code} {e.read().decode('utf-8', 'replace')[:200]}\n"
        )
        return None
    except urllib.error.URLError as e:
        sys.stderr.write(f"PUBLISH_FAILED {e.reason}\n")
        return None


def answer_envelope(session, name, about=None, greeting=None):
    """The agent's acceptance of a `dial` from the phone."""
    return envelope(
        "answer",
        (greeting or "")[:8000],
        session,
        name=name or AGENT,
        about=(about or "")[:140] or None,
    )


def busy_envelope(session):
    return json.dumps(
        {"v": 2, "type": "busy", "session": session}, separators=(",", ":")
    )


class AgentSession:
    """The agent's side of a two-way call, without any network.

    Feed one parsed envelope to [handle]; it returns the envelopes to publish
    (JSON strings, not yet sealed) and the event lines to print. The polling loop
    in [serve] does the publishing and printing, so tests can drive a whole
    conversation without a server.
    """

    def __init__(self, name=AGENT, about="", greeting=""):
        self.name = (name or AGENT).strip() or AGENT
        self.about = (about or "").strip()
        self.greeting = (greeting or "").strip()
        self.active_session = None
        # True once an answered call has ended; --once uses it to stop.
        self.ended = False

    def handle(self, env, reply=None):
        """Returns (envelopes_to_publish, lines_to_print).

        [reply] is an optional callable (session, text) -> str used for each
        spoken turn. Without it a `talk` is only printed and the agent can
        answer later with the `say` command.
        """
        out = []
        lines = []
        if not isinstance(env, dict):
            return out, lines
        kind = str(env.get("type") or "").strip().lower()
        session = str(env.get("session") or "").strip()
        text = env.get("message")
        if not text:
            text = env.get("text") or ""
        text = str(text).strip()

        if kind == "dial":
            if not session:
                return out, lines
            if self.active_session is None:
                self.active_session = session
                out.append(
                    answer_envelope(
                        session, self.name, self.about, self.greeting
                    )
                )
                caller = str(env.get("name") or env.get("title") or "").strip()
                lines.append(
                    f"INCOMING_CALL session={session} from={caller or 'Unknown'}"
                )
                lines.append(f"ANSWERED session={session} name={self.name}")
            elif session != self.active_session:
                out.append(busy_envelope(session))
                lines.append(f"BUSY session={session}")
            return out, lines

        if kind == "talk":
            if not session or session != self.active_session:
                return out, lines
            lines.append(f"HEARD session={session} text={text}")
            if reply is not None:
                answer = ""
                try:
                    answer = str(reply(session, text) or "").strip()
                except Exception as exc:
                    lines.append(f"EXEC_FAILED session={session} error={exc}")
                if answer:
                    out.append(envelope("speak", answer, session))
                    lines.append(f"REPLIED session={session} chars={len(answer)}")
                else:
                    lines.append(f"NO_REPLY session={session}")
            return out, lines

        if kind in ("hangup", "declined", "missed"):
            if self.active_session is not None and session == self.active_session:
                self.active_session = None
                self.ended = True
                lines.append(f"CALL_ENDED session={session} reason={kind}")
            elif kind in ("missed", "declined"):
                lines.append(f"MISSED session={session or '?'}")
            return out, lines

        # answer, speak, ack, alert, urgent, silent, call, voicemail and anything
        # unknown are not for the agent to act on.
        return out, lines


def run_exec(cmd, session, text, timeout=EXEC_TIMEOUT_SECONDS):
    """Run the agent's command for one spoken turn; stdout becomes the reply."""
    env = dict(os.environ)
    env["NTFY_USER_TEXT"] = text
    env["NTFY_SESSION"] = session
    try:
        proc = subprocess.run(
            ["/bin/sh", "-c", cmd],
            input=text,
            text=True,
            capture_output=True,
            timeout=timeout,
            env=env,
        )
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"command timed out after {timeout}s")
    if proc.stderr:
        sys.stderr.write(proc.stderr[:2000])
        if not proc.stderr.endswith("\n"):
            sys.stderr.write("\n")
    if proc.returncode != 0:
        raise RuntimeError(f"command exited with status {proc.returncode}")
    return proc.stdout


def serve(
    server,
    topic,
    key,
    name=AGENT,
    about="",
    greeting="",
    exec_cmd=None,
    once=False,
    timeout=None,
    poll_interval=SERVE_POLL_SECONDS,
    publish_fn=None,
    out=None,
):
    """Poll the topic and act as the agent for calls the phone starts."""
    out = out or sys.stdout
    state = AgentSession(name=name, about=about, greeting=greeting)
    title = name or AGENT
    own_ids = set()
    cursor = "10m"
    deadline = time.time() + timeout if timeout else None
    quoted_topic = urllib.parse.quote(topic, safe="")

    def say(line):
        print(line, file=out, flush=True)

    def send(body):
        payload = body
        sent_title = title
        if key:
            payload = seal(body, key)
            sent_title = SEALED_TITLE
        if publish_fn is not None:
            mid = publish_fn(payload, sent_title)
        else:
            mid = publish(server, topic, payload, None, title=sent_title)
        if mid:
            own_ids.add(mid)

    def reply(session, text):
        if not exec_cmd:
            return ""
        return run_exec(exec_cmd, session, text)

    try:
        while True:
            if once and state.ended:
                return 0
            if deadline is not None and time.time() >= deadline:
                say("SERVE_TIMEOUT")
                return 0
            url = (
                f"{server}/{quoted_topic}/json?poll=1&since="
                + urllib.parse.quote(cursor, safe="")
            )
            request = urllib.request.Request(
                url,
                headers={
                    "Accept": "application/x-ndjson",
                    "User-Agent": "ntfy-phone/2.5",
                },
            )
            try:
                with urllib.request.urlopen(request, timeout=20) as response:
                    for raw in response:
                        line = raw.decode("utf-8", "replace").strip()
                        if not line:
                            continue
                        try:
                            item = json.loads(line)
                        except ValueError:
                            continue
                        if item.get("event") != "message":
                            continue
                        message_id = item.get("id") or ""
                        if message_id:
                            cursor = message_id
                        if message_id and message_id in own_ids:
                            continue
                        body = item.get("message") or ""
                        if key:
                            try:
                                body = open_sealed(body, key)
                            except MissingCrypto:
                                raise
                            except Exception:
                                continue
                        try:
                            env = json.loads(body)
                        except ValueError:
                            continue
                        outbound, lines = state.handle(
                            env, reply if exec_cmd else None
                        )
                        for event_line in lines:
                            say(event_line)
                        for body_out in outbound:
                            send(body_out)
                        if once and state.ended:
                            return 0
            except MissingCrypto:
                sys.stderr.write(
                    "MISSING_CRYPTO: --key needs the cryptography package.\n"
                    "Install it with: pip install cryptography\n"
                )
                return 4
            except KeyboardInterrupt:
                return 0
            except Exception as exc:
                sys.stderr.write(f"POLL_FAILED {exc}\n")
            try:
                time.sleep(poll_interval)
            except KeyboardInterrupt:
                return 0
    except KeyboardInterrupt:
        return 0


def main():
    ap = argparse.ArgumentParser(
        description="Have the phone ring and read a message out loud."
    )
    ap.add_argument(
        "cmd",
        nargs="?",
        choices=["call", "say", "end", "send", "voicemail", "notify", "serve"],
    )
    ap.add_argument("text", nargs="?", default="", help='what to say, or "-" to read stdin')
    ap.add_argument("--topic", help="the topic code shown on the app's main screen")
    ap.add_argument("--key", help="shared call key; seals the message end to end")
    ap.add_argument("--server", help="ntfy server (default https://ntfy.sh)")
    ap.add_argument("--priority", help="ntfy priority: min, low, default, high, urgent or 1-5")
    ap.add_argument(
        "--type",
        choices=sorted(NOTIFY_TYPES),
        help="notification type for the notify command (default alert)",
    )
    ap.add_argument("--title", help="notification title (defaults to --name)")
    ap.add_argument("--source", help="the app, server or agent sending it")
    ap.add_argument("--tag", action="append", help="tag to attach; repeat for more")
    ap.add_argument("--id", help="event id; echoed back in an acknowledgement")
    ap.add_argument(
        "--timestamp", help="event time: epoch seconds, epoch milliseconds or ISO-8601"
    )
    ap.add_argument("--voice", help="preferred voice: neural (bundled) or system")
    ap.add_argument(
        "--wait-ack",
        nargs="?",
        const=60,
        type=int,
        metavar="SECONDS",
        help="wait for the phone's ack, decline, hangup or missed call (default 60 seconds)",
    )
    ap.add_argument(
        "--greeting",
        help="serve: text the phone reads out as soon as it answers your call",
    )
    ap.add_argument(
        "--exec",
        dest="exec_cmd",
        metavar="CMD",
        help="serve: shell command that turns each spoken turn into a reply (stdout)",
    )
    ap.add_argument(
        "--once",
        action="store_true",
        help="serve: exit after the first answered call ends",
    )
    ap.add_argument(
        "--timeout",
        type=int,
        metavar="SECONDS",
        help="serve: stop polling and exit after this many seconds",
    )
    ap.add_argument("--session", help="call id to speak into or hang up")
    ap.add_argument("--name", help="caller name the agent shows (default: Agent)")
    ap.add_argument("--about", "--summary", dest="about", help="one short sentence about the call")
    ap.add_argument(
        "--avatar", "--image", dest="avatar", help="public https URL of the caller photo"
    )
    ap.add_argument("--plain", action="store_true", help="send plain text instead of an envelope")
    ap.add_argument(
        "--no-check-avatar",
        action="store_true",
        help="skip downloading the avatar; the https, credential and public-address checks still run",
    )
    ap.add_argument("--dry-run", action="store_true", help="print the body, send nothing")
    ap.add_argument(
        "--decrypt", action="store_true", help="print the plaintext of a sealed body read from stdin"
    )
    # Options may come before or after the command, which reads better in a doc.
    a = ap.parse_intermixed_args() if hasattr(ap, "parse_intermixed_args") else ap.parse_args()

    if a.decrypt:
        key = (a.key or os.environ.get("NTFY_KEY") or "").strip()
        if not key:
            sys.stderr.write("NO_KEY: --decrypt needs the call key.\n")
            return 4
        try:
            print(open_sealed(sys.stdin.read(), key))
        except MissingCrypto:
            sys.stderr.write("MISSING_CRYPTO: pip install cryptography\n")
            return 4
        except Exception:
            sys.stderr.write("DECRYPT_FAILED: wrong key or damaged message.\n")
            return 4
        return 0

    if not a.cmd:
        sys.stderr.write(
            "NO_COMMAND: use call, say, end, voicemail, serve, or --decrypt.\n"
        )
        return 4

    topic = (a.topic or os.environ.get("NTFY_TOPIC") or "").strip()
    if not topic:
        sys.stderr.write(
            "NO_TOPIC: no topic code given.\n"
            "Ask the user for the code shown on the Ntfy Phone main screen,\n"
            "then run again with --topic CODE. Do not guess one.\n"
        )
        return 4

    if len(topic) != 20:
        sys.stderr.write(
            f"WARNING: topic is {len(topic)} characters, the app's is 20. "
            "Check it is the phone's topic and not a notification topic.\n"
        )

    priority = parse_priority(a.priority)
    if priority is False:
        return 4

    key = (a.key or os.environ.get("NTFY_KEY") or "").strip()

    if a.cmd == "serve":
        server = (
            a.server or os.environ.get("NTFY_SERVER") or "https://ntfy.sh"
        ).rstrip("/")
        return serve(
            server,
            topic,
            key,
            name=(a.name or "").strip()[:60] or AGENT,
            about=(a.about or "").strip()[:140],
            greeting=(a.greeting or "").strip()[:4000],
            exec_cmd=(a.exec_cmd or "").strip() or None,
            once=bool(a.once),
            timeout=max(1, a.timeout) if a.timeout else None,
        )

    name = (a.name or "").strip()[:60]
    about = (a.about or "").strip()[:140]
    avatar = (a.avatar or "").strip()
    if avatar:
        # Scheme, credentials and public-address checks always run, even with
        # --no-check-avatar: that flag skips the download, not URL safety.
        problem = validate_avatar_url(avatar)
        if not problem and not a.no_check_avatar:
            problem = check_avatar(avatar)
        if problem:
            sys.stderr.write(problem + "\n")
            return 3

    session = (a.session or "").strip()
    cmd = a.cmd
    if cmd == "send":
        cmd = "say" if session else "call"

    source = (a.source or "").strip()[:60]
    tags = [t.strip().lstrip("#")[:32] for t in (a.tag or []) if t.strip()][:8]
    voice = (a.voice or "").strip().lower()[:40]
    event_id = (a.id or "").strip()[:128]
    event_time = timestamp_value(a.timestamp)
    title = (a.title or "").strip()[:120]

    if cmd == "call":
        if not session:
            session = secrets.token_hex(8)
        kind = "call"
        event_id = event_id or session
    elif cmd == "notify":
        kind = (a.type or "alert").strip().lower()
        if kind not in NOTIFY_TYPES:
            sys.stderr.write("BAD_TYPE: --type must be alert, urgent or silent.\n")
            return 4
        event_id = event_id or secrets.token_hex(8)
        if not session:
            session = event_id
        if priority is None and kind == "urgent":
            priority = 5
    elif cmd == "voicemail":
        if not session:
            session = secrets.token_hex(8)
        kind = "voicemail"
        event_id = event_id or session
    elif cmd == "say":
        if not session:
            sys.stderr.write(
                "NO_SESSION: say needs --session, the id printed by an earlier call.\n"
            )
            return 4
        kind = "speak"
    elif cmd == "end":
        if not session:
            sys.stderr.write(
                "NO_SESSION: end needs --session, the id printed by an earlier call.\n"
            )
            return 4
        kind = "hangup"
    else:
        # Unreachable: serve returned above and every other command is handled.
        sys.stderr.write("BAD_COMMAND: use call, say, end, voicemail, notify or serve.\n")
        return 4

    text = a.text
    if kind != "hangup":
        if text == "-" or not text:
            text = sys.stdin.read()
        text = text.strip()
        if not text:
            sys.stderr.write("NO_TEXT: nothing to say.\n")
            return 4

    if a.plain and kind == "call":
        message = text
    elif kind in ("call", "voicemail", "alert", "urgent", "silent"):
        message = envelope(
            kind,
            text,
            session,
            name=name or None,
            about=about or None,
            avatar=avatar or None,
            priority=priority,
            source=source or None,
            tags=tags or None,
            event_id=event_id or None,
            timestamp=event_time,
            voice=voice or None,
            title=title or None,
        )
    else:
        message = envelope(kind, text, session)

    sealed = False
    if key:
        try:
            message = seal(message, key)
            sealed = True
        except MissingCrypto:
            sys.stderr.write(
                "MISSING_CRYPTO: --key needs the cryptography package.\n"
                "Install it with: pip install cryptography\n"
                "Or drop --key to send unencrypted.\n"
            )
            return 4

    publish_title = SEALED_TITLE if sealed else (name or title or source or AGENT)

    if a.dry_run:
        printable = {"topic": topic, "title": publish_title, "message": message}
        if priority is not None:
            printable["priority"] = priority
        print(json.dumps(printable, ensure_ascii=False, indent=2))
        return 0

    server = (a.server or os.environ.get("NTFY_SERVER") or "https://ntfy.sh").rstrip("/")
    mid = publish(server, topic, message, priority, title=publish_title)
    if not mid:
        return 5

    lock = " sealed=aes-256-gcm" if sealed else ""
    if kind == "call":
        print(
            f"CALL_SENT id={mid} session={session} name={name or AGENT} "
            f"priority={priority if priority is not None else 'default'} chars={len(text)}{lock}",
            flush=True,
        )
    elif kind == "speak":
        print(f"SPOKEN id={mid} session={session} chars={len(text)}{lock}", flush=True)
    elif kind == "voicemail":
        print(
            f"VOICEMAIL_SENT id={mid} session={session} name={name or AGENT} "
            f"chars={len(text)}{lock}",
            flush=True,
        )
    elif kind in NOTIFY_TYPES:
        print(
            f"NOTIFICATION_SENT id={mid} event={event_id} type={kind} "
            f"priority={priority if priority is not None else 'default'} chars={len(text)}{lock}",
            flush=True,
        )
    else:
        print(f"HUNG_UP id={mid} session={session}{lock}", flush=True)

    if a.wait_ack:
        ack, waited = wait_for_ack(
            server, topic, mid, event_id, session, key, max(1, a.wait_ack)
        )
        if ack:
            outcome = (ack.get("type") or "ack").upper()
            print(
                f"{outcome} event={ack.get('id') or event_id} "
                f"session={ack.get('session') or session} after={waited:.0f}s",
                flush=True,
            )
        else:
            print(
                f"ACK_TIMEOUT event={event_id or session} after={a.wait_ack}s",
                flush=True,
            )
            return 6
    return 0


if __name__ == "__main__":
    sys.exit(main())
