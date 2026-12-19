#!/usr/bin/env python3
"""Tests for the sender script. Run: python3 -m unittest discover -s python -v"""

import importlib.util
import io
import json
import os
import sys
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location("ntfy_phone", os.path.join(HERE, "ntfy-phone.py"))
assert SPEC and SPEC.loader
sender = importlib.util.module_from_spec(SPEC)
sys.modules["ntfy_phone"] = sender
SPEC.loader.exec_module(sender)


class EnvelopeTests(unittest.TestCase):
    def test_call_writes_universal_and_v1_fields(self):
        body = json.loads(
            sender.envelope(
                "call",
                "hello",
                "s-1",
                name="Build bot",
                about="Build failed",
                priority=4,
                source="ci",
                tags=["deploy", "#prod"],
                event_id="evt-1",
                timestamp=1765000000000,
                voice="neural",
            )
        )
        self.assertEqual(2, body["v"])
        self.assertEqual("call", body["type"])
        self.assertEqual("hello", body["text"])
        self.assertEqual("hello", body["message"])
        self.assertEqual("Build bot", body["name"])
        self.assertEqual("Build bot", body["title"])
        self.assertEqual("ci", body["source"])
        self.assertEqual(["deploy", "prod"], body["tags"])
        self.assertEqual("evt-1", body["id"])
        self.assertEqual(1765000000000, body["timestamp"])
        self.assertEqual("neural", body["voice"])
        self.assertEqual(4, body["priority"])

    def test_alert_has_no_call_fields(self):
        body = json.loads(sender.envelope("alert", "disk full", title="Disk"))
        self.assertEqual("alert", body["type"])
        self.assertEqual("Disk", body["title"])
        self.assertNotIn("name", body)
        self.assertNotIn("about", body)

    def test_tags_are_capped(self):
        body = json.loads(
            sender.envelope("alert", "x", tags=[f"t{i}" for i in range(20)])
        )
        self.assertEqual(8, len(body["tags"]))

    def test_timestamp_accepts_numbers_and_iso(self):
        self.assertEqual(1765000000, sender.timestamp_value("1765000000"))
        self.assertEqual("2025-12-06T05:46:40Z", sender.timestamp_value("2025-12-06T05:46:40Z"))
        self.assertIsNone(sender.timestamp_value(""))
        self.assertIsNone(sender.timestamp_value(None))

    def test_priority_names(self):
        self.assertEqual(5, sender.parse_priority("urgent"))
        self.assertEqual(1, sender.parse_priority("min"))
        self.assertEqual(3, sender.parse_priority("3"))
        self.assertIs(False, sender.parse_priority("nonsense"))


class AvatarTests(unittest.TestCase):
    def test_plain_http_is_refused(self):
        # The phone only downloads https images; the sender must not pretend otherwise.
        error = sender.validate_avatar_url("http://example.com/a.png", resolve=False)
        self.assertIsNotNone(error)
        self.assertIn("https", error)

    def test_embedded_credentials_are_refused(self):
        error = sender.validate_avatar_url("https://user:pass@example.com/a.png", resolve=False)
        self.assertIsNotNone(error)
        self.assertIn("username", error)

    def test_private_hosts_are_refused(self):
        for url in (
            "https://127.0.0.1/a.png",
            "https://192.168.1.10/a.png",
            "https://169.254.169.254/latest/meta-data",
            "https://[::1]/a.png",
            "https://printer.local/a.png",
        ):
            with self.subTest(url=url):
                self.assertIsNotNone(sender.validate_avatar_url(url))

    def test_public_address_is_allowed(self):
        self.assertIsNone(sender.validate_avatar_url("https://8.8.8.8/a.png"))

    def test_local_paths_are_refused(self):
        self.assertIsNotNone(sender.check_avatar("/tmp/a.png"))
        self.assertIsNotNone(sender.check_avatar("file:///tmp/a.png"))


class CryptoCompatibilityTests(unittest.TestCase):
    def test_seal_then_open_value_round_trip(self):
        try:
            sealed = sender.seal('{"type":"call","message":"hi"}', "a key")
        except sender.MissingCrypto:
            self.skipTest("cryptography package not installed")
        wrapper = json.loads(sealed)
        self.assertEqual("aes-256-gcm", wrapper["enc"])
        self.assertIn("salt", wrapper)
        self.assertEqual(
            '{"type":"call","message":"hi"}', sender.open_sealed(sealed, "a key")
        )

    def test_wrong_key_fails(self):
        try:
            sealed = sender.seal("secret", "a key")
        except sender.MissingCrypto:
            self.skipTest("cryptography package not installed")
        with self.assertRaises(Exception):
            sender.open_sealed(sealed, "another key")

    def test_each_message_gets_a_fresh_salt(self):
        try:
            a = json.loads(sender.seal("same", "key"))
            b = json.loads(sender.seal("same", "key"))
        except sender.MissingCrypto:
            self.skipTest("cryptography package not installed")
        self.assertNotEqual(a["salt"], b["salt"])
        self.assertNotEqual(a["iv"], b["iv"])


class AgentSessionTests(unittest.TestCase):
    def setUp(self):
        self.agent = sender.AgentSession(
            name="Buffy", about="Your assistant", greeting="Hello"
        )

    def test_dial_is_answered_with_greeting(self):
        out, lines = self.agent.handle(
            {"type": "dial", "session": "s-1", "name": "My phone"}
        )
        self.assertEqual(1, len(out))
        body = json.loads(out[0])
        self.assertEqual(2, body["v"])
        self.assertEqual("answer", body["type"])
        self.assertEqual("s-1", body["session"])
        self.assertEqual("Buffy", body["name"])
        self.assertEqual("Buffy", body["title"])
        self.assertEqual("Your assistant", body["about"])
        self.assertEqual("Hello", body["text"])
        self.assertEqual("Hello", body["message"])
        self.assertEqual("s-1", self.agent.active_session)
        self.assertEqual(
            [
                "INCOMING_CALL session=s-1 from=My phone",
                "ANSWERED session=s-1 name=Buffy",
            ],
            lines,
        )

    def test_answer_omits_empty_greeting_and_about(self):
        agent = sender.AgentSession(name="Buffy")
        out, _ = agent.handle({"type": "dial", "session": "s-2", "name": "Phone"})
        body = json.loads(out[0])
        self.assertEqual("answer", body["type"])
        self.assertNotIn("text", body)
        self.assertNotIn("message", body)
        self.assertNotIn("about", body)

    def test_second_dial_gets_busy_and_keeps_first_call(self):
        self.agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})
        out, lines = self.agent.handle(
            {"type": "dial", "session": "s-2", "name": "Other"}
        )
        self.assertEqual([{"v": 2, "type": "busy", "session": "s-2"}], [json.loads(out[0])])
        self.assertEqual(["BUSY session=s-2"], lines)
        self.assertEqual("s-1", self.agent.active_session)

    def test_talk_runs_reply_and_returns_speak(self):
        self.agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})
        seen = []

        def reply(session, text):
            seen.append((session, text))
            return "  You said: " + text + "  "

        out, lines = self.agent.handle(
            {"type": "talk", "session": "s-1", "text": "hello there"}, reply=reply
        )
        self.assertEqual([("s-1", "hello there")], seen)
        body = json.loads(out[0])
        self.assertEqual("speak", body["type"])
        self.assertEqual("s-1", body["session"])
        self.assertEqual("You said: hello there", body["text"])
        self.assertEqual("You said: hello there", body["message"])
        self.assertIn("HEARD session=s-1 text=hello there", lines)
        self.assertIn("REPLIED session=s-1 chars=21", lines)

    def test_talk_without_exec_only_reports_heard(self):
        self.agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})
        out, lines = self.agent.handle(
            {"type": "talk", "session": "s-1", "message": "hi"}
        )
        self.assertEqual([], out)
        self.assertEqual(["HEARD session=s-1 text=hi"], lines)

    def test_empty_or_failed_reply_gives_no_speak(self):
        self.agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})

        def failing(session, text):
            raise RuntimeError("boom")

        for fn in (lambda s, t: "   ", failing):
            with self.subTest(fn=fn):
                out, lines = self.agent.handle(
                    {"type": "talk", "session": "s-1", "text": "x"}, reply=fn
                )
                self.assertEqual([], out)
                self.assertTrue(
                    any(line.startswith("NO_REPLY session=s-1") for line in lines), lines
                )

    def test_talk_for_another_or_no_session_is_ignored(self):
        self.agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})
        for session in ("other", ""):
            out, lines = self.agent.handle(
                {"type": "talk", "session": session, "text": "hi"},
                reply=lambda s, t: "reply",
            )
            self.assertEqual([], out)
            self.assertEqual([], lines)

    def test_end_events_close_the_session(self):
        for kind in ("hangup", "declined", "missed"):
            with self.subTest(kind=kind):
                agent = sender.AgentSession(name="Buffy")
                agent.handle({"type": "dial", "session": "s-1", "name": "Phone"})
                out, lines = agent.handle({"type": kind, "session": "s-1"})
                self.assertEqual([], out)
                self.assertEqual([f"CALL_ENDED session=s-1 reason={kind}"], lines)
                self.assertIsNone(agent.active_session)
                self.assertTrue(agent.ended)
                out, lines = agent.handle(
                    {"type": "talk", "session": "s-1", "text": "late"},
                    reply=lambda s, t: "x",
                )
                self.assertEqual([], out)
                self.assertEqual([], lines)

    def test_missed_or_declined_without_active_call(self):
        for kind in ("missed", "declined"):
            out, lines = self.agent.handle({"type": kind, "session": "s-9"})
            self.assertEqual([], out)
            self.assertEqual(["MISSED session=s-9"], lines)
        out, lines = self.agent.handle({"type": "hangup", "session": "s-9"})
        self.assertEqual([], out)
        self.assertEqual([], lines)

    def test_unknown_and_agent_side_types_are_ignored(self):
        for kind in (
            "answer",
            "speak",
            "ack",
            "alert",
            "urgent",
            "silent",
            "call",
            "voicemail",
            "nonsense",
            "",
        ):
            with self.subTest(kind=kind):
                out, lines = self.agent.handle(
                    {"type": kind, "session": "s-1", "text": "x"},
                    reply=lambda s, t: "r",
                )
                self.assertEqual([], out)
                self.assertEqual([], lines)
        self.assertEqual([], self.agent.handle("not a dict")[0])

    def test_wait_terminal_types_include_missed(self):
        for kind in ("ack", "declined", "hangup", "missed"):
            self.assertIn(kind, sender.WAIT_TERMINAL_TYPES)

    def test_run_exec_sets_env_and_stdin(self):
        out = sender.run_exec(
            'printf "%s|%s|" "$NTFY_USER_TEXT" "$NTFY_SESSION"; cat', "s-1", "hi"
        )
        self.assertEqual("hi|s-1|hi", out)
        with self.assertRaises(RuntimeError):
            sender.run_exec("exit 3", "s-1", "hi")


class ServeLoopTests(unittest.TestCase):
    @staticmethod
    def _ndjson(messages):
        text = "".join(
            json.dumps({"id": f"m{i}", "event": "message", "message": m}) + "\n"
            for i, m in enumerate(messages)
        )
        response = io.BytesIO(text.encode("utf-8"))
        response.__enter__ = lambda *args: response
        response.__exit__ = lambda *args: None
        return response

    def test_serve_runs_a_whole_call(self):
        messages = [
            json.dumps({"type": "dial", "session": "s-1", "name": "My phone"}),
            json.dumps({"type": "talk", "session": "s-1", "text": "hello"}),
            json.dumps({"type": "hangup", "session": "s-1"}),
        ]
        published = []

        def fake_publish(body, title):
            published.append((body, title))
            return f"own-{len(published)}"

        out = io.StringIO()
        with mock.patch.object(
            sender.urllib.request, "urlopen", return_value=self._ndjson(messages)
        ):
            rc = sender.serve(
                "http://example.invalid",
                "12345678901234567890",
                "",
                name="Buffy",
                about="Your assistant",
                greeting="Hi there",
                exec_cmd="tr a-z A-Z",
                once=True,
                poll_interval=0.01,
                publish_fn=fake_publish,
                out=out,
            )
        self.assertEqual(0, rc)
        self.assertEqual(2, len(published))
        answer = json.loads(published[0][0])
        speak = json.loads(published[1][0])
        self.assertEqual("answer", answer["type"])
        self.assertEqual("Hi there", answer["text"])
        self.assertEqual("Buffy", answer["name"])
        self.assertEqual("Buffy", published[0][1])
        self.assertEqual("speak", speak["type"])
        self.assertEqual("s-1", speak["session"])
        self.assertEqual("HELLO", speak["text"])
        lines = out.getvalue().splitlines()
        self.assertIn("INCOMING_CALL session=s-1 from=My phone", lines)
        self.assertIn("ANSWERED session=s-1 name=Buffy", lines)
        self.assertIn("HEARD session=s-1 text=hello", lines)
        self.assertIn("REPLIED session=s-1 chars=5", lines)
        self.assertIn("CALL_ENDED session=s-1 reason=hangup", lines)

    def test_serve_skips_its_own_published_messages(self):
        # The answer is published as ntfy id own-1. If that id comes back in a
        # poll carrying a dial payload, it must be skipped (no BUSY, no answer).
        stream = (
            json.dumps({"id": "m0", "event": "message", "message": json.dumps(
                {"type": "dial", "session": "s-1", "name": "Phone"})}) + "\n"
            + json.dumps({"id": "own-1", "event": "message", "message": json.dumps(
                {"type": "dial", "session": "s-2", "name": "Other"})}) + "\n"
            + json.dumps({"id": "m2", "event": "message", "message": json.dumps(
                {"type": "hangup", "session": "s-1"})}) + "\n"
        )
        response = io.BytesIO(stream.encode("utf-8"))
        response.__enter__ = lambda *args: response
        response.__exit__ = lambda *args: None
        published = []

        def fake_publish(body, title):
            published.append((body, title))
            return "own-1"

        out = io.StringIO()
        with mock.patch.object(sender.urllib.request, "urlopen", return_value=response):
            rc = sender.serve(
                "http://example.invalid",
                "12345678901234567890",
                "",
                name="Buffy",
                once=True,
                poll_interval=0.01,
                publish_fn=fake_publish,
                out=out,
            )
        self.assertEqual(0, rc)
        self.assertEqual(1, len(published))
        lines = out.getvalue().splitlines()
        self.assertNotIn("BUSY session=s-2", lines)
        self.assertIn("CALL_ENDED session=s-1 reason=hangup", lines)

    def test_serve_seals_answers_when_a_key_is_set(self):
        try:
            sender.seal("{}", "key")
        except sender.MissingCrypto:
            self.skipTest("cryptography package not installed")
        dial = json.dumps({"type": "dial", "session": "s-1", "name": "Phone"})
        published = []

        def fake_publish(body, title):
            published.append((body, title))
            return f"own-{len(published)}"

        out = io.StringIO()
        with mock.patch.object(
            sender.urllib.request,
            "urlopen",
            side_effect=lambda request, timeout=20: self._ndjson([dial]),
        ):
            rc = sender.serve(
                "http://example.invalid",
                "12345678901234567890",
                "the-key",
                name="Buffy",
                greeting="Hello",
                timeout=0.2,
                poll_interval=0.05,
                publish_fn=fake_publish,
                out=out,
            )
        self.assertEqual(0, rc)
        self.assertEqual(1, len(published))
        payload, title = published[0]
        self.assertEqual(sender.SEALED_TITLE, title)
        wrapper = json.loads(payload)
        self.assertEqual("aes-256-gcm", wrapper["enc"])
        opened = json.loads(sender.open_sealed(payload, "the-key"))
        self.assertEqual("answer", opened["type"])
        self.assertEqual("Hello", opened["text"])

    def test_serve_prints_missed_without_an_active_call(self):
        missed = json.dumps({"type": "missed", "session": "s-7"})
        out = io.StringIO()
        with mock.patch.object(
            sender.urllib.request,
            "urlopen",
            side_effect=lambda request, timeout=20: self._ndjson([missed]),
        ):
            rc = sender.serve(
                "http://example.invalid",
                "12345678901234567890",
                "",
                name="Buffy",
                timeout=0.2,
                poll_interval=0.05,
                publish_fn=lambda body, title: None,
                out=out,
            )
        self.assertEqual(0, rc)
        self.assertIn("MISSED session=s-7", out.getvalue().splitlines())


if __name__ == "__main__":
    unittest.main()
