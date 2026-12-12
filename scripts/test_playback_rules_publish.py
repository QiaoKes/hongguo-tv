# SPDX-License-Identifier: GPL-3.0-only
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from cryptography.exceptions import InvalidSignature
import publish_playback_rules as rules


class PublishTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.prepared = self.root / "prepared"
        self.output = self.root / "output"
        self.manifest = self.output / "manifest.json"
        self.key = rules.Ed25519PrivateKey.generate()
        self.public = self.key.public_key().public_bytes_raw()

    def receipt(self):
        raw = (self.prepared / "candidate.json").read_bytes()
        (self.prepared / "validated.json").write_bytes(rules.encode(dict(
            schema=1, descriptor_sha256=rules.digest(raw), validated_by="kotlin-rules-runtime")))

    def sign(self):
        rules.sign(self.prepared, 2, None, self.output, self.key, self.public)

    def test_profile_and_revision(self):
        rules.prepare("1.0", False, self.prepared)
        self.receipt()
        self.sign()
        control = rules.verify_publication(self.manifest, self.output, None, self.public)
        with self.assertRaises(ValueError):
            rules.transition(self.manifest, control, self.public)
        control["revision"] += 1
        control["module"]["sha256"] = "1" * 64
        with self.assertRaises(ValueError):
            rules.transition(self.manifest, control, self.public)
        with self.assertRaises(InvalidSignature):
            rules.verify(self.manifest)
        with patch("time.time", return_value=control["expires_at"]), self.assertRaises(ValueError):
            rules.verify(self.manifest, self.public)
        next((self.output / "profiles").iterdir()).write_bytes(b"{}")
        with self.assertRaises(ValueError):
            rules.verify_publication(self.manifest, self.output, None, self.public)

    def test_disable(self):
        rules.prepare("", True, self.prepared)
        self.receipt()
        self.sign()
        self.assertFalse(rules.verify(self.manifest, self.public)["enabled"])
        self.assertEqual(list(self.output.iterdir()), [self.manifest])

    def test_kotlin_receipt_and_unchanged_bytes_required(self):
        rules.prepare("1.0", False, self.prepared)
        with self.assertRaises(FileNotFoundError):
            self.sign()
        self.receipt()
        (self.prepared / "module.json").write_bytes(b"{}")
        with self.assertRaises(ValueError):
            self.sign()
        self.assertFalse(self.output.exists())

    def test_no_script_candidates(self):
        rules.prepare("1.0", False, self.prepared)
        path = self.prepared / "candidate.json"
        candidate = json.loads(path.read_bytes())
        candidate["kind"] = "js"
        path.write_bytes(rules.encode(candidate))
        self.receipt()
        with self.assertRaises(ValueError):
            self.sign()


if __name__ == "__main__":
    unittest.main()
