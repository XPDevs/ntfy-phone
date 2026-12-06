#!/usr/bin/env python3
"""Tests for the sender script. Run: python3 -m unittest discover -s python -v"""

import importlib.util
import json
import os
import sys
import unittest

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


if __name__ == "__main__":
    unittest.main()
